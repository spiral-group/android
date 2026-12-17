/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.presence

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** What the server says of a user's presence, read once (`UserPresence.swift`). */
data class Presence(
    val state: State,
    /** How long before [receivedAt] the server last saw the user act. */
    val lastActiveAgoMillis: Long?,
    /** Synapse: active within the last minute. */
    val currentlyActive: Boolean,
    /** Set instead of the exact fields when either side hides their presence (ADR-0084). */
    val lastSeenBucket: LastSeenBucket?,
    /** When this answer arrived: [lastActiveAgoMillis] ages from here. */
    val receivedAt: Instant,
    val isAgent: Boolean = false,
    /** The owner paused this agent; only the owner is told. */
    val isAgentPaused: Boolean = false,
) {
    enum class State {
        Online,
        Unavailable,
        Offline,
    }

    enum class LastSeenBucket {
        Recently,
        WithinWeek,
        WithinMonth,
        LongAgo,
    }

    /** The green dot: online and active in the last minute. Never for a coarse answer, whose «recently» includes «now» on purpose. */
    val isOnline: Boolean
        get() = lastSeenBucket == null && state == State.Online && currentlyActive && !isAgentPaused

    val lastActiveAt: Instant?
        get() = lastActiveAgoMillis?.let { receivedAt.minusMillis(it) }

    /**
     * Shows the same as [other] (`UserPresence.isEquivalent`): online is online whatever the last activity; otherwise the same state,
     * activity and bucket, and a last activity within 5 s, as every poll moves it by the request's jitter.
     */
    fun isEquivalent(other: Presence): Boolean {
        if (isOnline && other.isOnline) return true
        if (state != other.state || currentlyActive != other.currentlyActive || lastSeenBucket != other.lastSeenBucket) return false
        val mine = lastActiveAt
        val theirs = other.lastActiveAt
        return when {
            mine == null || theirs == null -> mine == theirs
            else -> abs(mine.toEpochMilli() - theirs.toEpochMilli()) < EQUIVALENCE_JITTER_MILLIS
        }
    }

    private companion object {
        /** Every poll moves the last activity by the request's jitter. */
        const val EQUIVALENCE_JITTER_MILLIS = 5_000L
    }
}

/** The line under a name, as a key and its arguments; the words and the formats of time and date are the caller's. */
sealed interface PresenceText {
    data object Paused : PresenceText
    data object Online : PresenceText
    data object JustNow : PresenceText
    data class MinutesAgo(val minutes: Int) : PresenceText
    data class TodayAt(val time: LocalTime) : PresenceText
    data class YesterdayAt(val time: LocalTime) : PresenceText

    /** [withYear] only when it isn't this year. */
    data class OnDate(val date: LocalDate, val withYear: Boolean) : PresenceText
    data object Recently : PresenceText
    data object WithinWeek : PresenceText
    data object WithinMonth : PresenceText
    data object LongAgo : PresenceText

    companion object {
        private const val MINUTE_MILLIS = 60_000L
        private const val HOUR_MILLIS = 60 * MINUTE_MILLIS

        /**
         * `UserPresence.statusText`: «online»; «last seen just now / 5 minutes ago / today at 14:32 / yesterday at 21:10 / on 12
         * September»; or, for a coarse answer, its bucket. `null` when there is nothing to say. Evaluate again as time passes.
         */
        fun of(presence: Presence, now: Instant, zone: ZoneId): PresenceText? {
            if (presence.isAgentPaused) return Paused
            // An agent's last activity stays at its setup time, so it has no «last seen» to tell.
            if (presence.isAgent && !presence.isOnline) return null
            presence.lastSeenBucket?.let {
                return when (it) {
                    Presence.LastSeenBucket.Recently -> Recently
                    Presence.LastSeenBucket.WithinWeek -> WithinWeek
                    Presence.LastSeenBucket.WithinMonth -> WithinMonth
                    Presence.LastSeenBucket.LongAgo -> LongAgo
                }
            }
            if (presence.isOnline) return Online
            val lastActiveAt = presence.lastActiveAt ?: return null
            val ago = now.toEpochMilli() - lastActiveAt.toEpochMilli()
            if (ago < MINUTE_MILLIS) return JustNow
            if (ago < HOUR_MILLIS) return MinutesAgo((ago / MINUTE_MILLIS).toInt())
            val seen = lastActiveAt.atZone(zone)
            val today = now.atZone(zone).toLocalDate()
            val time = seen.toLocalTime().withSecond(0).withNano(0)
            return when (seen.toLocalDate()) {
                today -> TodayAt(time)
                today.minusDays(1) -> YesterdayAt(time)
                else -> OnDate(seen.toLocalDate(), withYear = seen.year != today.year)
            }
        }
    }
}
