/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.spiralpush.api.NotificationDecision
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * One tap on an approval's notification (W5 § 11.2), one per (session, approval).
 *
 * @property sessionId the account the notification was for.
 * @property approvalId the card, lowercased as the app compares it.
 * @property decision the button tapped.
 * @property tapId which tap it is: a newer one replaces a waiting one.
 * @property tappedAt when, by the phone's clock in milliseconds: a run much later sends nothing, a kept one is dropped after a day.
 * @property state whether its decision was sent.
 */
data class ApprovalActionEntry(
    val sessionId: SessionId,
    val approvalId: String,
    val decision: NotificationDecision,
    val tapId: String,
    val tappedAt: Long,
    val state: State,
) {
    enum class State {
        /** Written by the tap; nothing was sent yet. */
        Waiting,

        /** Its decision was sent, or is being: whether it arrived is known only from the card. Never sent again. */
        Sending,
    }

    override fun toString(): String = "ApprovalActionEntry($approvalId, $decision, $state)"
}

/**
 * Where the taps are kept, in the app's storage, so that a killed process loses none (W5 § 11.1 step 5). Each change is one atomic
 * edit of the file: the receiver, the run and the card never see half of another's.
 */
interface ApprovalActionStore {
    /** The taps of [sessionId] as they change. */
    fun entries(sessionId: SessionId): Flow<List<ApprovalActionEntry>>

    /** A tap still waiting for its run is dropped; one sending stays. */
    suspend fun dropWaiting(sessionId: SessionId, approvalId: String)

    suspend fun get(sessionId: SessionId, approvalId: String): ApprovalActionEntry?

    suspend fun all(): List<ApprovalActionEntry>

    /** Writes [entry] over a waiting one of the same card; `false`, and nothing written, when one of it is sending. */
    suspend fun putUnlessSending(entry: ApprovalActionEntry): Boolean

    /** Marks the card's waiting tap as sending and answers it; `null` when there is none, or it is sending already. */
    suspend fun markSending(sessionId: SessionId, approvalId: String): ApprovalActionEntry?

    suspend fun remove(sessionId: SessionId, approvalId: String)

    /** Removes [entry]'s tap only: a newer tap of the card, written meanwhile, stays for its own run. */
    suspend fun removeTap(entry: ApprovalActionEntry)

    /** The session is gone: all of its taps go. */
    suspend fun removeSession(sessionId: SessionId)
}

/** Ids compared as the app's own are: `ApprovalId` is lowercased. */
internal fun String.approvalKey(): String = lowercase(Locale.ROOT)

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<ApprovalActionStore>())
class DataStoreApprovalActionStore(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
    sessionObserver: SessionObserver,
) : ApprovalActionStore, SessionListener {
    // One DataStore per file in the process: this class is the app's only one of it
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_approval_actions")

    init {
        sessionObserver.addListener(this)
    }

    /** A sign-out takes the account's taps: none is sent with it gone (its work is cancelled with the session's, by tag). */
    override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) = removeSession(SessionId(userId))

    /**
     * A sign-in starts with none: a tap written as the account signed out, after its taps were taken, is never sent for it when it signs
     * in again.
     */
    override suspend fun onSessionCreated(userId: String) = removeSession(SessionId(userId))

    override fun entries(sessionId: SessionId): Flow<List<ApprovalActionEntry>> = store.data
        .map { preferences -> preferences.entries(sessionId) }
        .distinctUntilChanged()

    override suspend fun dropWaiting(sessionId: SessionId, approvalId: String) {
        store.edit { preferences ->
            val key = key(sessionId, approvalId)
            if (preferences.entry(key)?.state == ApprovalActionEntry.State.Waiting) preferences.remove(key)
        }
    }

    override suspend fun get(sessionId: SessionId, approvalId: String): ApprovalActionEntry? = store.data.first().entry(key(sessionId, approvalId))

    override suspend fun all(): List<ApprovalActionEntry> = store.data.first().let { preferences ->
        preferences.asMap().keys.mapNotNull { preferences.entry(stringPreferencesKey(it.name)) }
    }

    override suspend fun putUnlessSending(entry: ApprovalActionEntry): Boolean {
        var isWritten = false
        store.edit { preferences ->
            val key = key(entry.sessionId, entry.approvalId)
            if (preferences.entry(key)?.state != ApprovalActionEntry.State.Sending) {
                preferences[key] = entry.encode()
                isWritten = true
            }
        }
        return isWritten
    }

    override suspend fun markSending(sessionId: SessionId, approvalId: String): ApprovalActionEntry? {
        var marked: ApprovalActionEntry? = null
        store.edit { preferences ->
            val key = key(sessionId, approvalId)
            val entry = preferences.entry(key)?.takeIf { it.state == ApprovalActionEntry.State.Waiting } ?: return@edit
            val sending = entry.copy(state = ApprovalActionEntry.State.Sending)
            preferences[key] = sending.encode()
            marked = sending
        }
        return marked
    }

    override suspend fun remove(sessionId: SessionId, approvalId: String) {
        store.edit { it.remove(key(sessionId, approvalId)) }
    }

    override suspend fun removeTap(entry: ApprovalActionEntry) {
        store.edit { preferences ->
            val key = key(entry.sessionId, entry.approvalId)
            if (preferences.entry(key)?.tapId == entry.tapId) preferences.remove(key)
        }
    }

    override suspend fun removeSession(sessionId: SessionId) {
        store.edit { preferences -> preferences.entries(sessionId).forEach { preferences.remove(key(it.sessionId, it.approvalId)) } }
    }

    private fun Preferences.entries(sessionId: SessionId): List<ApprovalActionEntry> {
        val prefix = prefix(sessionId)
        return asMap().keys.filter { it.name.startsWith(prefix) }.mapNotNull { entry(stringPreferencesKey(it.name)) }
    }

    private fun Preferences.entry(key: Preferences.Key<String>): ApprovalActionEntry? = this[key]?.let { decode(key.name, it) }
}

private const val KEY_PREFIX = "tap|"
private const val SEPARATOR = '|'

private fun prefix(sessionId: SessionId) = "$KEY_PREFIX${sessionId.value}$SEPARATOR"

private fun key(sessionId: SessionId, approvalId: String) = stringPreferencesKey("${prefix(sessionId)}${approvalId.approvalKey()}")

/** Neither an MXID nor a UUID holds the separator; the session and the card are read from the key. */
private fun ApprovalActionEntry.encode(): String = listOf(decision.name, tapId, tappedAt.toString(), state.name).joinToString(SEPARATOR.toString())

/** A value this build can't read is no tap: it sends nothing, and the next tap of the card writes over it. */
private fun decode(keyName: String, value: String): ApprovalActionEntry? {
    val ids = keyName.removePrefix(KEY_PREFIX)
    val split = ids.lastIndexOf(SEPARATOR).takeIf { keyName.startsWith(KEY_PREFIX) && it > 0 } ?: return null
    val fields = value.split(SEPARATOR)
    if (fields.size != 4) return null
    return ApprovalActionEntry(
        sessionId = SessionId(ids.substring(0, split)),
        approvalId = ids.substring(split + 1),
        decision = NotificationDecision.entries.firstOrNull { it.name == fields[0] } ?: return null,
        tapId = fields[1],
        tappedAt = fields[2].toLongOrNull() ?: return null,
        state = ApprovalActionEntry.State.entries.firstOrNull { it.name == fields[3] } ?: return null,
    )
}
