/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.dateformatter.impl

import android.os.Build
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.time.Instant

/** The short days of the Calls tab; the first table is iPhone's (`CallsDayTests`), so that both apps write a day the same way. */
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class DateFormatterShortDayTest : RobolectricTest() {
    private fun shortDay(date: String, now: String, language: String): String {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        return try {
            createFormatter(now).format(Instant.parse(date).toEpochMilliseconds(), DateFormatterMode.TimeOrShortDay, useRelative = true)
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun check(now: String, vararg expected: Triple<String, String, String>) = expected.forEach { (language, date, text) ->
        assertWithMessage("$language: $date").that(shortDay(date, now, language)).isEqualTo(text)
    }

    @Test
    fun `the time today, the weekday this week, the date in figures before, as on iPhone`() = check(
        // A Tuesday
        now = "2007-01-09T09:41:00Z",
        Triple("en-GB", "2007-01-09T09:41:00Z", "09:41"),
        Triple("en-GB", "2007-01-08T09:41:00Z", "Mon"),
        Triple("en-GB", "2007-01-03T09:41:00Z", "Wed"),
        Triple("en-GB", "2007-01-02T09:41:00Z", "02/01"),
        Triple("en-GB", "2006-12-28T09:41:00Z", "28/12"),
        Triple("en-GB", "2005-12-05T09:41:00Z", "05/12/05"),
        Triple("en-US", "2006-12-28T09:41:00Z", "12/28"),
        Triple("uk-UA", "2007-01-08T09:41:00Z", "пн"),
        Triple("uk-UA", "2006-12-28T09:41:00Z", "28.12"),
        Triple("uk-UA", "2005-12-05T09:41:00Z", "05.12.05"),
    )

    @Test
    fun `a day ends at midnight, and the week with the start of its sixth day back`() = check(
        now = "2007-01-09T00:05:00Z",
        Triple("uk-UA", "2007-01-09T00:00:00Z", "00:00"),
        Triple("uk-UA", "2007-01-08T23:59:59Z", "пн"),
        Triple("uk-UA", "2007-01-03T00:00:00Z", "ср"),
        Triple("uk-UA", "2007-01-02T23:59:59Z", "02.01"),
    )

    @Test
    fun `the year is said once it is over a year ago, not in another year`() = check(
        now = "2007-01-09T09:41:00Z",
        Triple("uk-UA", "2006-01-10T09:41:00Z", "10.01"),
        Triple("uk-UA", "2006-01-09T09:41:00Z", "09.01"),
        Triple("uk-UA", "2006-01-09T09:40:59Z", "09.01.06"),
    )

    @Test
    fun `a phone whose clock is in the past says the weekday of a call it takes for a later one`() = check(
        now = "2007-01-09T09:41:00Z",
        Triple("en-GB", "2007-01-10T09:41:00Z", "Wed"),
        Triple("en-GB", "2007-03-01T09:41:00Z", "Thu"),
    )
}
