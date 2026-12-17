/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.presence

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.presence.Presence.LastSeenBucket
import io.element.android.libraries.spiralrules.presence.Presence.State
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** W10 § 7.5, `UserPresenceTests.swift` § Equivalence: an answer that shows the same isn't news. */
class PresenceEquivalenceTest {
    private val now: Instant = LocalDate.of(2026, 10, 4).atTime(15, 0).toInstant(ZoneOffset.UTC)

    private fun seen(at: Instant, receivedAt: Instant = now, state: State = State.Offline) = Presence(
        state = state,
        lastActiveAgoMillis = receivedAt.toEpochMilli() - at.toEpochMilli(),
        currentlyActive = false,
        lastSeenBucket = null,
        receivedAt = receivedAt,
    )

    @Test
    fun `online is online whatever the last activity`() {
        val first = Presence(State.Online, lastActiveAgoMillis = 1_000, currentlyActive = true, lastSeenBucket = null, receivedAt = now)
        val later = Presence(State.Online, lastActiveAgoMillis = 2_000, currentlyActive = true, lastSeenBucket = null, receivedAt = now.plusSeconds(30))
        assertThat(first.isEquivalent(later)).isTrue()
    }

    @Test
    fun `the same last activity within the jitter is the same`() {
        val lastActive = now.minusSeconds(600)
        val first = seen(lastActive)
        assertThat(first.isEquivalent(seen(lastActive.plusSeconds(2), receivedAt = now.plusSeconds(10)))).isTrue()
        assertThat(first.isEquivalent(seen(lastActive.plusSeconds(60), receivedAt = now.plusSeconds(10)))).isFalse()
    }

    @Test
    fun `a change of state or bucket is news`() {
        val lastActive = now.minusSeconds(600)
        assertThat(seen(lastActive).isEquivalent(seen(lastActive, state = State.Unavailable))).isFalse()

        val coarse = seen(lastActive).copy(lastSeenBucket = LastSeenBucket.Recently)
        assertThat(seen(lastActive).isEquivalent(coarse)).isFalse()

        val coarser = coarse.copy(lastSeenBucket = LastSeenBucket.WithinWeek)
        assertThat(coarse.isEquivalent(coarser)).isFalse()
    }

    @Test
    fun `a last activity that comes or goes is news`() {
        val exact = seen(now.minusSeconds(600))
        assertThat(exact.isEquivalent(exact.copy(lastActiveAgoMillis = null))).isFalse()
        assertThat(exact.copy(lastActiveAgoMillis = null).isEquivalent(exact.copy(lastActiveAgoMillis = null))).isTrue()
    }
}
