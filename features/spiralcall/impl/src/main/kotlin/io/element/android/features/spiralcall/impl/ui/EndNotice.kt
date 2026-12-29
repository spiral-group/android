/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import timber.log.Timber

/**
 * A refused call's end as its notification carries it (D9): everything the call screen needs to show the same alert, and to place the
 * call again, when the registry no longer has that end (the process died since, or later ends pushed it out). [alert] is a
 * [CallAlert.RingRefused] or [CallAlert.Failed] of [CallFailure.RING_KEYS_NOT_SHARED]; [title] is the call's, as its screen shows it.
 */
data class EndNotice(
    val callId: String,
    val sessionId: SessionId,
    val roomId: RoomId,
    val media: CallMedia,
    val title: String,
    val alert: CallAlert,
) {
    val end: CallEnd
        get() = CallEnd.Failed(if (alert is CallAlert.RingRefused) CallFailure.RING_REFUSED else CallFailure.RING_KEYS_NOT_SHARED)

    /** Whether «Call anyway» is offered: one's own device is looked at in Settings, the keys' failure has only OK. */
    val canCallAnyway: Boolean
        get() = alert is CallAlert.RingRefused && alert.reason != CallAlert.RingRefused.Reason.OWN_DEVICE

    /** Its extras on the call screen's explicit intent. */
    fun putInto(intent: Intent): Intent = intent
        .putExtra(EXTRA_SESSION_ID, sessionId.value)
        .putExtra(EXTRA_ROOM_ID, roomId.value)
        .putExtra(EXTRA_MEDIA, media.name)
        .putExtra(EXTRA_TITLE, title)
        .putExtra(EXTRA_REASON, if (alert is CallAlert.RingRefused) alert.reason.name else KEYS_NOT_SHARED)
        .putExtra(EXTRA_NAME, (alert as? CallAlert.RingRefused)?.name)

    companion object {
        internal const val EXTRA_SESSION_ID = "md.spiral.EXTRA_SESSION_ID"
        internal const val EXTRA_ROOM_ID = "md.spiral.EXTRA_ROOM_ID"
        internal const val EXTRA_MEDIA = "md.spiral.EXTRA_MEDIA"
        internal const val EXTRA_TITLE = "md.spiral.EXTRA_END_TITLE"
        internal const val EXTRA_REASON = "md.spiral.EXTRA_END_REASON"
        internal const val EXTRA_NAME = "md.spiral.EXTRA_END_NAME"
        private const val KEYS_NOT_SHARED = "KEYS_NOT_SHARED"

        /** Longer than any name or title the screen shows, and than an event id: anything longer was not made by us. */
        private const val MAX_TEXT = 512

        /** The notice of call [call]'s end, if it waits for the person (a refused ring naming someone, keys not shared). */
        internal fun of(call: CallSnapshot, profiles: Map<String, MemberProfile>): EndNotice? {
            val alert = when (call.state.end) {
                CallEnd.Failed(CallFailure.RING_REFUSED) -> call.state.ringRefusal?.alert(call, profiles) ?: return null
                CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED) -> CallAlert.Failed(CallFailure.RING_KEYS_NOT_SHARED)
                else -> return null
            }
            return EndNotice(call.id, call.sessionId, call.roomId, call.media, call.title, alert)
        }

        /** Whether [intent] is a notice's, well formed or not. */
        internal fun isIn(intent: Intent): Boolean = intent.hasExtra(EXTRA_REASON)

        /**
         * The notice [intent] carries, read as untrusted though the screen isn't exported: every field must be what [putInto] writes,
         * ids in Matrix's shapes, texts bounded; anything else is no notice, and the screen opens nothing.
         */
        internal fun from(intent: Intent, callId: String?): EndNotice? {
            val id = callId?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT } ?: return null
            val session = intent.getStringExtra(EXTRA_SESSION_ID)?.takeIf(MatrixPatterns::isUserId) ?: return null
            val room = intent.getStringExtra(EXTRA_ROOM_ID)?.takeIf(MatrixPatterns::isRoomId) ?: return null
            val media = CallMedia.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_MEDIA) } ?: return null
            val title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.length <= MAX_TEXT } ?: return null
            val reason = intent.getStringExtra(EXTRA_REASON) ?: return null
            val name = intent.getStringExtra(EXTRA_NAME)
            val alert = if (reason == KEYS_NOT_SHARED) {
                if (name != null) return null
                CallAlert.Failed(CallFailure.RING_KEYS_NOT_SHARED)
            } else {
                val refused = CallAlert.RingRefused.Reason.entries.firstOrNull { it.name == reason } ?: return null
                val named = name?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT } ?: return null
                CallAlert.RingRefused(refused, named)
            }
            return EndNotice(id, SessionId(session), RoomId(room), media, title, alert)
        }
    }
}

/** Whether a notice's account is still signed in here and knows its room: a notice of a signed-out account, or a room gone, shows nothing. */
fun interface EndNoticeRooms {
    suspend fun isKnown(sessionId: SessionId, roomId: RoomId): Boolean
}

@ContributesBinding(AppScope::class)
class MatrixEndNoticeRooms(private val matrixClientProvider: MatrixClientProvider) : EndNoticeRooms {
    override suspend fun isKnown(sessionId: SessionId, roomId: RoomId): Boolean = runCatchingExceptions {
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return@runCatchingExceptions false
        client.getRoom(roomId)?.use { true } ?: false
    }
        .onFailure { Timber.w("A refused call's room couldn't be read: %s", it.javaClass.simpleName) }
        .getOrDefault(false)
}
