/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import kotlin.time.Duration.Companion.hours

/** How many spent rings each account keeps across the process's death. */
const val MAX_KEPT_SPENT_RINGS = 16

/**
 * How long a spent ring is kept (operator's decision on the review, 2026-12-21): a day, not its ring time, so a push retried minutes
 * later (the pusher's or WorkManager's backoff) rings nothing either. An event id is never reused, so no real ring is silenced.
 */
val SPENT_RING_LIFETIME_MS = 24.hours.inWholeMilliseconds

/**
 * The rings spent here (declined, answered, missed, over), kept past the process's death (1.0.5, iOS's «A spent ring is forgotten
 * when the process dies»). The slots' own spent list lives in memory; a push of one of these rings delivered again to a new
 * process rings nothing. Each account keeps its newest [MAX_KEPT_SPENT_RINGS], each for [SPENT_RING_LIFETIME_MS] after it
 * was spent, and loses them at sign-out.
 */
interface SpentRings {
    /** Whether ring [eventId] of [sessionId] was spent here within [SPENT_RING_LIFETIME_MS]. */
    suspend fun isSpent(sessionId: SessionId, eventId: EventId): Boolean

    /** Rings [eventIds] of [sessionId] are spent now. */
    suspend fun spend(sessionId: SessionId, eventIds: List<EventId>)

    /** [sessionId] signed out: none of its rings is kept. */
    suspend fun forget(sessionId: SessionId)
}

/**
 * One small file for every account, an entry per line: `<wall-clock expiry in ms> <event id>`. The wall clock, not
 * `elapsedRealtime`: the entries outlive the process and may outlive a reboot. A line that can't be read is dropped.
 *
 * A sign-out forgets its account only in a process where the registry runs, so the first use in each process tidies the file: the
 * accounts no longer signed in here go, and so do the expired lines.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStoreSpentRings(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
    private val systemClock: SystemClock,
    private val sessionStore: SessionStore,
) : SpentRings {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_spent_rings")
    private val tidying = Mutex()
    private var isTidy = false

    override suspend fun isSpent(sessionId: SessionId, eventId: EventId): Boolean {
        tidyOnce()
        val now = systemClock.epochMillis()
        return decode(store.data.first()[keyOf(sessionId)]).any { it.eventId == eventId.value && it.expiresAtMs > now }
    }

    override suspend fun spend(sessionId: SessionId, eventIds: List<EventId>) {
        if (eventIds.isEmpty()) return
        tidyOnce()
        val now = systemClock.epochMillis()
        val added = eventIds.map { it.value }.distinct()
        store.edit { preferences ->
            val key = keyOf(sessionId)
            val kept = decode(preferences[key]).filter { it.expiresAtMs > now && it.eventId !in added }
            val next = (kept + added.map { Entry(it, now + SPENT_RING_LIFETIME_MS) }).takeLast(MAX_KEPT_SPENT_RINGS)
            preferences[key] = encode(next)
        }
    }

    override suspend fun forget(sessionId: SessionId) {
        store.edit { it.remove(keyOf(sessionId)) }
    }

    /**
     * Once per process. The accounts signed in can't be read: only the expired lines go, and it is tried again at the next use (a
     * failed read is no sign-out of every account).
     */
    private suspend fun tidyOnce() = tidying.withLock {
        if (isTidy) return@withLock
        val signedIn = runCatchingExceptions { sessionStore.getAllSessions().map { it.userId }.toSet() }
            .onFailure { Timber.w("The accounts couldn't be read to tidy the spent rings: %s", it.javaClass.simpleName) }
            .getOrNull()
        val now = systemClock.epochMillis()
        store.edit { preferences ->
            preferences.asMap().keys.filter { it.name.startsWith(KEY_PREFIX) }.forEach { anyKey ->
                val key = stringPreferencesKey(anyKey.name)
                val live = decode(preferences[key]).filter { it.expiresAtMs > now }
                when {
                    signedIn != null && anyKey.name.removePrefix(KEY_PREFIX) !in signedIn -> preferences.remove(key)
                    live.isEmpty() -> preferences.remove(key)
                    else -> preferences[key] = encode(live)
                }
            }
        }
        isTidy = signedIn != null
    }

    private data class Entry(val eventId: String, val expiresAtMs: Long)

    private fun keyOf(sessionId: SessionId) = stringPreferencesKey("$KEY_PREFIX${sessionId.value}")

    private fun encode(entries: List<Entry>) = entries.joinToString("\n") { "${it.expiresAtMs} ${it.eventId}" }

    private fun decode(value: String?): List<Entry> = value.orEmpty().lineSequence().mapNotNull { line ->
        val expiresAtMs = line.substringBefore(' ').toLongOrNull() ?: return@mapNotNull null
        val eventId = line.substringAfter(' ', missingDelimiterValue = "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Entry(eventId, expiresAtMs)
    }.toList()
}

private const val KEY_PREFIX = "spent:"
