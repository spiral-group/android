/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.spiralcall.api.CallRedials
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.cryptography.api.EncryptionDecryptionService
import io.element.android.libraries.cryptography.api.EncryptionResult
import io.element.android.libraries.cryptography.api.SecretKeyRepository
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

/** What a redial from the system's call log starts again: the call's account, room and kind, nothing more. Never logged. */
data class CallBackTarget(val sessionId: SessionId, val roomId: RoomId, val media: CallMedia) {
    override fun toString(): String = "CallBackTarget($media)"
}

/**
 * The calls the system's call log has from us, by the UUID Telecom gave each at `addCall` (T3, § 3): what a redial (`ACTION_CALL_BACK`)
 * starts. We never read the log (no `READ_CALL_LOG`, Q6 (a)), so it keeps the last [CAPACITY] calls, is emptied when the person turns the
 * integration off, and loses an account's calls at its sign-out and its deletion, or at the next start when this process didn't hear it.
 */
interface CallBackTable {
    /** [ring]: the call's own in the account's history; null when it isn't known, or not yet ([rang]). */
    suspend fun record(callId: String, target: CallBackTarget, ring: SpiralCallQuery? = null)

    /** The call kept under [callId] rang as [ring], which is known only once the room has it. */
    suspend fun rang(callId: String, ring: SpiralCallQuery)

    /** The call logged under [callId]; null when it isn't kept. A failure to read is a failure, never «not kept». */
    suspend fun find(callId: String): Result<CallBackTarget?>

    /** Everything: the person turned the integration off (`ACTION_VOIP_CALL_LOG_PREFERENCE`). */
    suspend fun clear()

    /** Every call of [sessionId]: its sign-out, its account's deletion. */
    suspend fun clearSession(sessionId: SessionId)

    /** The rings known of [sessionId]'s calls. */
    suspend fun rings(sessionId: SessionId): List<SpiralCallQuery>

    /** The calls of [sessionId] that rang as [ringIds]: deleted from its history. */
    suspend fun forget(sessionId: SessionId, ringIds: Set<EventId>)

    /** Every call of an account not in [sessionIds]: the start, for sign-outs this process didn't hear ([CallBacksStartupHook]). */
    suspend fun retainOnly(sessionIds: Set<SessionId>)

    companion object {
        /** The last calls kept, newest last. */
        const val CAPACITY = 500
    }
}

/** The table as the call history sees it. */
@ContributesBinding(AppScope::class)
class DefaultCallRedials(private val table: CallBackTable) : CallRedials {
    override suspend fun callsOf(sessionId: SessionId): List<SpiralCallQuery> = table.rings(sessionId)

    override suspend fun forget(sessionId: SessionId, callIds: Set<EventId>) = table.forget(sessionId, callIds)
}

/**
 * One file in `noBackupFilesDir` (never in a cloud backup or a device transfer), AES-GCM under a Keystore key of its own, as the contact
 * matches are kept (T2). What can't be read can't be read again: the file and the key go, and the redials of the calls before go with them.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<CallBackTable>())
class KeyStoreCallBackTable(
    @ApplicationContext context: Context,
    private val secretKeyRepository: SecretKeyRepository,
    private val encryption: EncryptionDecryptionService,
    private val dispatchers: CoroutineDispatchers,
    sessionObserver: SessionObserver,
) : CallBackTable, SessionListener {
    private val file = File(context.noBackupFilesDir, FILE)
    private val mutex = Mutex()

    init {
        sessionObserver.addListener(this)
    }

    override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) = clearSession(SessionId(userId))

    override suspend fun record(callId: String, target: CallBackTarget, ring: SpiralCallQuery?) = mutex.withLock {
        val kept = read().getOrElse { emptyList() }.filter { it.callId != callId }
        keep((kept + Stored.of(callId, target, ring)).takeLast(CallBackTable.CAPACITY))
    }

    override suspend fun rang(callId: String, ring: SpiralCallQuery) = mutex.withLock {
        val calls = read().getOrElse { emptyList() }.toMutableList()
        val index = calls.indexOfLast { it.callId == callId }
        if (index >= 0) {
            calls[index] = calls[index].copy(ringId = ring.callId.value, rangMillis = ring.rangMillis)
            keep(calls)
        }
    }

    private suspend fun keep(calls: List<Stored>) {
        write(calls).onFailure {
            Timber.w("A call's redial could not be kept: ${it.javaClass.simpleName}")
            // A key that throws would refuse every later write too: the next one starts with a new key
            withContext(dispatchers.io) { runCatchingExceptions { remove() } }
        }
    }

    override suspend fun rings(sessionId: SessionId): List<SpiralCallQuery> = mutex.withLock {
        read().getOrElse { emptyList() }.filter { it.sessionId == sessionId.value }.mapNotNull { it.toRing() }
    }

    override suspend fun forget(sessionId: SessionId, ringIds: Set<EventId>) =
        keepOnly { call -> call.sessionId != sessionId.value || ringIds.none { it.value == call.ringId } }

    override suspend fun find(callId: String): Result<CallBackTarget?> = mutex.withLock {
        read().map { calls -> calls.lastOrNull { it.callId == callId }?.toTarget() }
    }

    override suspend fun clear() = mutex.withLock {
        withContext(dispatchers.io) {
            runCatchingExceptions { remove() }.onFailure { Timber.w("The calls' redials could not be cleared: ${it.javaClass.simpleName}") }
        }
        Unit
    }

    override suspend fun clearSession(sessionId: SessionId) = keepOnly { it.sessionId != sessionId.value }

    override suspend fun retainOnly(sessionIds: Set<SessionId>) = keepOnly { call -> sessionIds.any { it.value == call.sessionId } }

    /** The calls [keeps] says; the file and its key go when none is left. */
    private suspend fun keepOnly(keeps: (Stored) -> Boolean) = mutex.withLock {
        val calls = read().getOrElse { return@withLock }
        val kept = calls.filter(keeps)
        if (kept.size == calls.size) return@withLock
        val written = if (kept.isEmpty()) {
            withContext(dispatchers.io) { runCatchingExceptions { remove() } }
        } else {
            write(kept)
        }
        written.onFailure {
            Timber.w("Redials could not be removed, every redial goes: ${it.javaClass.simpleName}")
            withContext(dispatchers.io) { runCatchingExceptions { remove() } }
        }
        Unit
    }

    /** What can't be read is removed with its key, and the table goes on empty; only a failure of that removal is a failure. */
    private suspend fun read(): Result<List<Stored>> = withContext(dispatchers.io) {
        val read = runCatchingExceptions {
            if (!file.exists()) return@runCatchingExceptions emptyList()
            val key = secretKeyRepository.getOrCreateKey(KEY_ALIAS, requiresUserAuthentication = false)
            val plain = encryption.decrypt(key, EncryptionResult.fromBase64(file.readText()))
            decode(plain)
        }
        val failure = read.exceptionOrNull() ?: return@withContext read
        Timber.w("The calls' redials could not be read, they are removed: ${failure.javaClass.simpleName}")
        runCatchingExceptions {
            remove()
            emptyList()
        }
    }

    private suspend fun write(calls: List<Stored>): Result<Unit> = withContext(dispatchers.io) {
        runCatchingExceptions {
            val key = secretKeyRepository.getOrCreateKey(KEY_ALIAS, requiresUserAuthentication = false)
            val sealed = encryption.encrypt(key, json.encodeToString(StoredCalls(calls)).encodeToByteArray()).toBase64()
            val partial = File(file.parentFile, file.name + PARTIAL)
            file.parentFile?.mkdirs()
            partial.writeText(sealed)
            check(partial.renameTo(file)) { "rename" }
        }
    }

    private suspend fun remove() {
        file.delete()
        secretKeyRepository.deleteKey(KEY_ALIAS)
    }

    /** No message and no cause, so that no log or crash report carries what was stored. */
    internal class UnreadableCalls : Exception()

    @Serializable
    private data class StoredCalls(val calls: List<Stored>)

    @Serializable
    internal data class Stored(
        @SerialName("id") val callId: String,
        @SerialName("session") val sessionId: String,
        @SerialName("room") val roomId: String,
        @SerialName("video") val isVideo: Boolean,
        /** The ring's event; none in what an earlier build kept, for a call that rang nobody, and until the room has the ring. */
        @SerialName("ring") val ringId: String? = null,
        @SerialName("rang") val rangMillis: Long? = null,
    ) {
        fun toTarget() = CallBackTarget(SessionId(sessionId), RoomId(roomId), if (isVideo) CallMedia.VIDEO else CallMedia.AUDIO)

        fun toRing() = ringId?.let { SpiralCallQuery(EventId(it), rangMillis) }

        companion object {
            fun of(callId: String, target: CallBackTarget, ring: SpiralCallQuery?) =
                Stored(callId, target.sessionId.value, target.roomId.value, target.media == CallMedia.VIDEO, ring?.callId?.value, ring?.rangMillis)
        }
    }

    internal companion object {
        const val FILE = "spiral_call_backs"
        private const val PARTIAL = ".partial"
        const val KEY_ALIAS = "spiral_call_backs"

        private val json = Json { ignoreUnknownKeys = true }

        fun decode(plain: ByteArray): List<Stored> = runCatchingExceptions {
            json.decodeFromString<StoredCalls>(plain.decodeToString()).calls
        }.getOrElse {
            // A decoder's message quotes its input: the ids
            throw UnreadableCalls()
        }
    }
}
