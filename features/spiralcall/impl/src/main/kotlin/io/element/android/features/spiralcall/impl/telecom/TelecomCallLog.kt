/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds
import io.element.android.libraries.spiral.strings.R as SpiralR

/** The system's call log as [DefaultCallTelecom] tells it of our calls (T3, § 3). */
interface TelecomCallLog {
    /** The row [call] makes in the system's call log; null: it stays out of it (below Android 16.1, or nothing to name it by). */
    suspend fun entryOf(call: TelecomCallAttributes): TelecomLogEntry?

    /** Telecom took [call], which is logged, under [callId]: a redial from its row finds it. */
    suspend fun logged(callId: String, call: TelecomCallAttributes)

    /** The call logged under [callId] rang as [ring], known after it was logged. */
    suspend fun rang(callId: String, ring: SpiralCallQuery)
}

/** No call log: every call stays out of it, as before T3. */
object NoCallLog : TelecomCallLog {
    override suspend fun entryOf(call: TelecomCallAttributes): TelecomLogEntry? = null

    override suspend fun logged(callId: String, call: TelecomCallAttributes) = Unit

    override suspend fun rang(callId: String, ring: SpiralCallQuery) = Unit
}

/** The device's side of the call log: its Android version, and the name a row falls back to. */
interface CallLogDevice {
    /** `Build.VERSION.SDK_INT_FULL`, or the major version × 100 000 before Android 16 has it. */
    val sdkIntFull: Int

    /** «Spiral audio call», «Spiral video call»: the name of every row but a matched person's the book names. */
    fun fallbackName(isVideo: Boolean): String
}

/** The DM's other person's phone-book entry, by which they matched on this device (T2). */
fun interface CallLogContacts {
    suspend fun bookEntry(sessionId: SessionId, userId: UserId): BookEntry?
}

@ContributesBinding(AppScope::class)
class DefaultTelecomCallLog(
    private val device: CallLogDevice,
    private val contacts: CallLogContacts,
    private val table: CallBackTable,
) : TelecomCallLog {
    override suspend fun entryOf(call: TelecomCallAttributes): TelecomLogEntry? {
        val subject = call.subject ?: return null
        if (!CallLogRule.isLogSupported(device.sdkIntFull)) return null
        val book = subject.peer?.takeIf { subject.kind == CallLogKind.DIRECT }?.let { peer -> boundedBookEntry(subject.sessionId, peer) }
        return CallLogRule.entry(subject, book, device.fallbackName(call.isVideo))
    }

    override suspend fun logged(callId: String, call: TelecomCallAttributes) {
        val subject = call.subject ?: return
        if (call.log == null) return
        table.record(callId, CallBackTarget(subject.sessionId, subject.roomId, if (call.isVideo) CallMedia.VIDEO else CallMedia.AUDIO), call.ring)
    }

    override suspend fun rang(callId: String, ring: SpiralCallQuery) = table.rang(callId, ring)

    /**
     * The book's entry within [BOOK_BOUND], or null: the row goes without a number and Telecom is told of the ring. The query runs
     * outside this call's scope, so a content provider that ignores cancellation can't hold the ring past the bound (the T3 review);
     * its late answer is dropped.
     */
    private suspend fun boundedBookEntry(sessionId: SessionId, peer: UserId): BookEntry? {
        val query = CoroutineScope(currentCoroutineContext().minusKey(Job)).async { contacts.bookEntry(sessionId, peer) }
        return try {
            withTimeoutOrNull(BOOK_BOUND) { query.await() }
        } finally {
            query.cancel()
        }
    }

    private companion object {
        /** How long the book may take for a call's row: Telecom is told of a ring while it rings. */
        val BOOK_BOUND = 1.seconds
    }
}

@ContributesBinding(AppScope::class)
class AndroidCallLogDevice(
    @ApplicationContext private val context: Context,
) : CallLogDevice {
    override val sdkIntFull: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) Build.VERSION.SDK_INT_FULL else Build.VERSION.SDK_INT * SDK_FULL_FACTOR

    override fun fallbackName(isVideo: Boolean): String =
        context.getString(if (isVideo) SpiralR.string.screen_native_call_incoming_video else SpiralR.string.screen_native_call_incoming_voice)

    private companion object {
        const val SDK_FULL_FACTOR = 100_000
    }
}

/**
 * The match store's entry for the DM's other person (T2: their own phone-book entry, never what the server sent), with the book's name
 * when the book may be read. Several numbers: the first in E.164's order, so a row's number doesn't change from call to call.
 */
@ContributesBinding(AppScope::class)
class AndroidCallLogContacts(
    @ApplicationContext private val context: Context,
    private val store: ContactMatchStore,
    private val dispatchers: CoroutineDispatchers,
) : CallLogContacts {
    override suspend fun bookEntry(sessionId: SessionId, userId: UserId): BookEntry? {
        val matches = store.forUser(sessionId, userId).getOrElse {
            // No number for this row: it is logged as an unmatched person's
            Timber.w("The contact matches couldn't be read for a call's row: %s", it.javaClass.simpleName)
            return null
        }
        val match = matches.minByOrNull { it.number.value } ?: return null
        val lookupUri = ContactsContract.Contacts.CONTENT_LOOKUP_URI.buildUpon().appendPath(match.lookupKey).build()
        return BookEntry(match.number, lookupUri.toString(), name(lookupUri))
    }

    private suspend fun name(lookupUri: Uri): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return withContext(dispatchers.io) {
            runCatchingExceptions {
                context.contentResolver.query(lookupUri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.onFailure { Timber.w("The book's name couldn't be read for a call's row: %s", it.javaClass.simpleName) }.getOrNull()
        }
    }
}
