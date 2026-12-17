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
import java.time.LocalTime
import java.time.ZoneOffset

/** `UserPresenceTests.swift`: UTC, now 2026-10-04 15:00. */
class PresenceTextTest {
    private val zone = ZoneOffset.UTC
    private val now = date(2026, 10, 4, 15)

    private fun date(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Instant =
        LocalDate.of(year, month, day).atTime(hour, minute).toInstant(zone)

    private fun seen(at: Instant, receivedAt: Instant = now, state: State = State.Offline, isAgent: Boolean = false) = Presence(
        state = state,
        lastActiveAgoMillis = receivedAt.toEpochMilli() - at.toEpochMilli(),
        currentlyActive = false,
        lastSeenBucket = null,
        receivedAt = receivedAt,
        isAgent = isAgent,
    )

    private fun text(presence: Presence, at: Instant = now) = PresenceText.of(presence, at, zone)

    @Test
    fun `online and active reads online`() {
        val presence = seen(now, state = State.Online).copy(currentlyActive = true)
        assertThat(presence.isOnline).isTrue()
        assertThat(text(presence)).isEqualTo(PresenceText.Online)
    }

    @Test
    fun `under a minute is just now`() {
        assertThat(text(seen(now))).isEqualTo(PresenceText.JustNow)
        assertThat(text(seen(now.minusSeconds(59)))).isEqualTo(PresenceText.JustNow)
    }

    @Test
    fun `under an hour counts minutes`() {
        assertThat(text(seen(now.minusSeconds(60)))).isEqualTo(PresenceText.MinutesAgo(1))
        assertThat(text(seen(now.minusSeconds(5 * 60)))).isEqualTo(PresenceText.MinutesAgo(5))
        assertThat(text(seen(now.minusSeconds(59 * 60)))).isEqualTo(PresenceText.MinutesAgo(59))
    }

    @Test
    fun `later today and yesterday give the time`() {
        assertThat(text(seen(date(2026, 10, 4, 13, 5)))).isEqualTo(PresenceText.TodayAt(LocalTime.of(13, 5)))
        assertThat(text(seen(date(2026, 10, 3, 21, 10)))).isEqualTo(PresenceText.YesterdayAt(LocalTime.of(21, 10)))
        assertThat(text(seen(date(2026, 10, 4, 0, 1)))).isInstanceOf(PresenceText.TodayAt::class.java)
        assertThat(text(seen(date(2026, 10, 3, 0, 0)))).isInstanceOf(PresenceText.YesterdayAt::class.java)
    }

    @Test
    fun `older gives the date, and the year only when it differs`() {
        assertThat(text(seen(date(2026, 10, 2, 23, 59)))).isEqualTo(PresenceText.OnDate(LocalDate.of(2026, 10, 2), withYear = false))
        assertThat(text(seen(date(2026, 9, 12, 10)))).isEqualTo(PresenceText.OnDate(LocalDate.of(2026, 9, 12), withYear = false))
        assertThat(text(seen(date(2025, 3, 1, 12)))).isEqualTo(PresenceText.OnDate(LocalDate.of(2025, 3, 1), withYear = true))
    }

    @Test
    fun `just after midnight an hour ago is still minutes`() {
        val lateNight = date(2026, 10, 4, 0, 20)
        assertThat(text(seen(date(2026, 10, 3, 23, 50), receivedAt = lateNight), at = lateNight)).isEqualTo(PresenceText.MinutesAgo(30))
    }

    @Test
    fun `it ages from when the answer arrived`() {
        val presence = seen(now.minusSeconds(30))
        assertThat(text(presence)).isEqualTo(PresenceText.JustNow)
        assertThat(text(presence, at = now.plusSeconds(10 * 60))).isEqualTo(PresenceText.MinutesAgo(10))
        assertThat(text(presence, at = now.plusSeconds(3 * 60 * 60))).isEqualTo(PresenceText.TodayAt(LocalTime.of(14, 59)))
    }

    @Test
    fun `online but idle reads as last seen`() {
        val presence = seen(now.minusSeconds(3 * 60), state = State.Online)
        assertThat(presence.isOnline).isFalse()
        assertThat(text(presence)).isEqualTo(PresenceText.MinutesAgo(3))
    }

    @Test
    fun `without a time there is nothing to say`() {
        assertThat(text(seen(now).copy(lastActiveAgoMillis = null))).isNull()
    }

    @Test
    fun `a bucket is shown as given, and is never online`() {
        fun coarse(bucket: LastSeenBucket) = seen(now, state = State.Online).copy(lastActiveAgoMillis = null, currentlyActive = true, lastSeenBucket = bucket)
        assertThat(text(coarse(LastSeenBucket.Recently))).isEqualTo(PresenceText.Recently)
        assertThat(text(coarse(LastSeenBucket.WithinWeek))).isEqualTo(PresenceText.WithinWeek)
        assertThat(text(coarse(LastSeenBucket.WithinMonth))).isEqualTo(PresenceText.WithinMonth)
        assertThat(text(coarse(LastSeenBucket.LongAgo))).isEqualTo(PresenceText.LongAgo)
        assertThat(coarse(LastSeenBucket.Recently).isOnline).isFalse()
    }

    @Test
    fun `an offline agent has no last seen, an online one reads online, a paused one says so`() {
        assertThat(text(seen(now.minusSeconds(600), isAgent = true))).isNull()
        assertThat(text(seen(now, isAgent = true).copy(lastActiveAgoMillis = null, lastSeenBucket = LastSeenBucket.Recently))).isNull()
        val online = seen(now, state = State.Online, isAgent = true).copy(currentlyActive = true)
        assertThat(text(online)).isEqualTo(PresenceText.Online)
        val paused = online.copy(isAgentPaused = true)
        assertThat(paused.isOnline).isFalse()
        assertThat(text(paused)).isEqualTo(PresenceText.Paused)
    }
}
