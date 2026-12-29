/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import android.text.format.DateFormat
import dev.zacsweers.metro.Inject
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import io.element.android.services.toolbox.api.systemclock.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The day somebody joined: today and yesterday in the app's words, then the day and the month, and the year once it is another one. No
 * weekday: the look the operator chose has none, and in Ukrainian «субота» under a name reads badly (iPhone has the same form).
 */
@Inject
class JoinedDays(
    private val dateFormatter: DateFormatter,
    private val clock: SystemClock,
) {
    fun of(joinedAtMillis: Long): String {
        val zone = ZoneId.systemDefault()
        val nowMillis = clock.epochMillis()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val day = Instant.ofEpochMilli(joinedAtMillis).atZone(zone).toLocalDate()
        return when {
            // A phone's clock behind the server's: nobody joins tomorrow
            day >= today -> inWords(nowMillis)
            day == today.minusDays(1) -> inWords(joinedAtMillis)
            else -> dayAndMonth(day, today, Locale.getDefault())
        }
    }

    private fun inWords(millis: Long) = dateFormatter.format(millis, DateFormatterMode.Day, useRelative = true)
}

internal fun dayAndMonth(day: LocalDate, today: LocalDate, locale: Locale): String {
    val fields = if (day.year == today.year) "d MMMM" else "d MMMM y"
    return MonthCase.ofPattern(DateFormat.getBestDateTimePattern(locale, fields) ?: fields, locale).format(day)
}
