/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class JoinedDaysTest {
    private val phoneLocale = Locale.getDefault()
    private val now = millis("2026-12-26T00:30")
    private val days = JoinedDays(FakeDateFormatter(), FakeSystemClock(now))

    @Before
    fun ukrainian() = Locale.setDefault(Locale.forLanguageTag("uk"))

    @After
    fun asBefore() = Locale.setDefault(phoneLocale)

    @Test
    fun `today and yesterday are the app's words, by the calendar and not by hours`() {
        assertThat(days.of(millis("2026-12-26T00:05"))).isEqualTo(inWords(now))
        val yesterday = millis("2026-12-25T00:10")
        assertThat(days.of(yesterday)).isEqualTo(inWords(yesterday))
    }

    @Test
    fun `from the third day it is the day and the month, never a weekday`() {
        assertThat(days.of(millis("2026-12-24T23:50"))).isEqualTo("24 грудня")
        assertThat(days.of(millis("2026-06-06T12:00"))).isEqualTo("6 червня")
    }

    @Test
    fun `another year is said`() {
        assertThat(days.of(millis("2025-12-31T12:00"))).startsWith("31 грудня 2025")
    }

    @Test
    fun `a phone whose clock is behind says today`() {
        assertThat(days.of(millis("2026-12-27T09:00"))).isEqualTo(inWords(now))
    }

    private fun inWords(at: Long) = "$at ${DateFormatterMode.Day} true"

    private fun millis(local: String) = LocalDateTime.parse(local).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
