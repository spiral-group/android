/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.libraries.spiralrules.presence.Presence.LastSeenBucket
import io.element.android.libraries.spiralrules.presence.Presence.State
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * W10 § 7.5: the words of the presence line, iOS's `UserPresenceTests.swift` one to one: en_GB in UTC, a 24-hour clock, now Sunday
 * 4 October 2026, 15:00. `PresenceTextTest` proves which line is chosen; this proves what it says.
 */
class PresenceWordsTest : RobolectricTest() {
    private val zone = ZoneOffset.UTC
    private val now = date(2026, 10, 4, 15)
    private lateinit var context: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        // en_GB has a 24-hour clock; said here too, as Android lets the device choose
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        val configuration = Configuration(app.resources.configuration).apply { setLocale(Locale.UK) }
        context = app.createConfigurationContext(configuration)
    }

    private fun date(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Instant =
        LocalDate.of(year, month, day).atTime(hour, minute).toInstant(zone)

    private fun presence(
        state: State = State.Offline,
        lastActiveAgoMillis: Long? = null,
        currentlyActive: Boolean = false,
        bucket: LastSeenBucket? = null,
        receivedAt: Instant = now,
        isAgent: Boolean = false,
        isAgentPaused: Boolean = false,
    ) = Presence(state, lastActiveAgoMillis, currentlyActive, bucket, receivedAt, isAgent, isAgentPaused)

    /** Offline, last active at [at], as answered at [receivedAt]. */
    private fun seen(at: Instant, receivedAt: Instant = now, state: State = State.Offline) =
        presence(state = state, lastActiveAgoMillis = receivedAt.toEpochMilli() - at.toEpochMilli(), receivedAt = receivedAt)

    private fun text(presence: Presence, at: Instant = now): String? = PresenceText.of(presence, at, zone)?.toWords(context)

    // Exact

    @Test
    fun `online and active reads online`() {
        assertThat(text(presence(State.Online, lastActiveAgoMillis = 3_000, currentlyActive = true))).isEqualTo("online")
    }

    @Test
    fun `under a minute is just now`() {
        assertThat(text(seen(now))).isEqualTo("last seen just now")
        assertThat(text(seen(now.minusSeconds(59)))).isEqualTo("last seen just now")
    }

    @Test
    fun `under an hour counts minutes`() {
        assertThat(text(seen(now.minusSeconds(60)))).isEqualTo("last seen 1 minute ago")
        assertThat(text(seen(now.minusSeconds(5 * 60)))).isEqualTo("last seen 5 minutes ago")
        assertThat(text(seen(now.minusSeconds(59 * 60)))).isEqualTo("last seen 59 minutes ago")
    }

    @Test
    fun `later today and yesterday give the time`() {
        assertThat(text(seen(date(2026, 10, 4, 13, 5)))).isEqualTo("last seen today at 13:05")
        assertThat(text(seen(date(2026, 10, 3, 21, 10)))).isEqualTo("last seen yesterday at 21:10")
        // The day's edges; how the locale pads midnight's hour is its own business
        assertThat(text(seen(date(2026, 10, 4, 0, 1)))).startsWith("last seen today at ")
        assertThat(text(seen(date(2026, 10, 3, 0, 0)))).startsWith("last seen yesterday at ")
    }

    @Test
    fun `a device on a 12-hour clock gets the time with its period`() {
        // Decision 1 of P1: the time follows the device's 12/24-hour setting, not the locale's
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "12")
        val words = text(seen(date(2026, 10, 3, 21, 10)))
        assertThat(words).startsWith("last seen yesterday at 9:10")
        assertThat(words).containsMatch("(?i)pm$")
    }

    @Test
    fun `older gives the date and the year only when it differs`() {
        assertThat(text(seen(date(2026, 10, 2, 23, 59)))).isEqualTo("last seen on 2 October")
        assertThat(text(seen(date(2026, 9, 12, 10)))).isEqualTo("last seen on 12 September")
        assertThat(text(seen(date(2025, 3, 1, 12)))).isEqualTo("last seen on 1 March 2025")
    }

    @Test
    fun `just after midnight an hour ago is still minutes`() {
        val lateNight = date(2026, 10, 4, 0, 20)
        assertThat(text(seen(date(2026, 10, 3, 23, 50), receivedAt = lateNight), at = lateNight)).isEqualTo("last seen 30 minutes ago")
    }

    @Test
    fun `it ages from when the answer arrived`() {
        val presence = seen(now.minusSeconds(30))
        assertThat(text(presence)).isEqualTo("last seen just now")
        assertThat(text(presence, at = now.plusSeconds(10 * 60))).isEqualTo("last seen 10 minutes ago")
        assertThat(text(presence, at = now.plusSeconds(3 * 60 * 60))).isEqualTo("last seen today at 14:59")
    }

    @Test
    fun `online but idle reads as last seen`() {
        assertThat(text(presence(State.Online, lastActiveAgoMillis = 3 * 60_000, currentlyActive = false))).isEqualTo("last seen 3 minutes ago")
    }

    @Test
    fun `without a time there is nothing to say`() {
        assertThat(text(presence(State.Offline, lastActiveAgoMillis = null))).isNull()
    }

    // Coarse

    @Test
    fun `a bucket is shown as given`() {
        assertThat(text(presence(bucket = LastSeenBucket.Recently))).isEqualTo("last seen recently")
        assertThat(text(presence(bucket = LastSeenBucket.WithinWeek))).isEqualTo("last seen within a week")
        assertThat(text(presence(bucket = LastSeenBucket.WithinMonth))).isEqualTo("last seen within a month")
        assertThat(text(presence(bucket = LastSeenBucket.LongAgo))).isEqualTo("last seen a long time ago")
    }

    @Test
    fun `a bucket is never online`() {
        assertThat(text(presence(State.Online, lastActiveAgoMillis = 1_000, currentlyActive = true, bucket = LastSeenBucket.Recently)))
            .isEqualTo("last seen recently")
    }

    // Agents

    @Test
    fun `an offline agent has no last seen`() {
        assertThat(text(presence(State.Offline, lastActiveAgoMillis = 13 * 60_000, isAgent = true))).isNull()
        assertThat(text(presence(State.Offline, bucket = LastSeenBucket.Recently, isAgent = true))).isNull()
    }

    @Test
    fun `an online agent reads online`() {
        assertThat(text(presence(State.Online, lastActiveAgoMillis = 3_000, currentlyActive = true, isAgent = true))).isEqualTo("online")
    }

    @Test
    fun `a paused agent says so`() {
        val paused = presence(State.Online, lastActiveAgoMillis = 3_000, currentlyActive = true, isAgent = true, isAgentPaused = true)
        assertThat(text(paused)).isEqualTo("Paused")
    }
}
