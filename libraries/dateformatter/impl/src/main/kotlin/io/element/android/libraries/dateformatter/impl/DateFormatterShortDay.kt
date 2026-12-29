/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.dateformatter.impl

import android.text.format.DateFormat
import dev.zacsweers.metro.Inject
import kotlinx.datetime.toJavaLocalDateTime
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The day of a call in the Calls tab, as short as the language has it ([DateFormatterMode.TimeOrShortDay]). iPhone's rules
 * (`Date.formattedForCalls`), so that both apps write a day the same way: a later day too, on a phone whose clock is in the past, is a
 * weekday.
 *
 * [DateFormatterMode.TimeOrShortDay]: io.element.android.libraries.dateformatter.api.DateFormatterMode.TimeOrShortDay
 */
@Inject
class DateFormatterShortDay(
    private val localDateTimeProvider: LocalDateTimeProvider,
    private val dateFormatters: DateFormatters,
) {
    private class Formatters(val locale: Locale) {
        val weekday = of("EEE")
        val date = of("ddMM")
        val dateWithYear = of("ddMMyy")

        private fun of(skeleton: String) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }

    @Volatile private var formatters: Formatters? = null

    fun format(timestamp: Long): String {
        val day = localDateTimeProvider.providesFromTimestamp(timestamp)
        val now = localDateTimeProvider.providesNow()
        if (day.date == now.date) return dateFormatters.formatTime(day)
        return formattersNow().format(day.toJavaLocalDateTime(), now.toJavaLocalDateTime())
    }

    private fun Formatters.format(day: LocalDateTime, now: LocalDateTime): String = when {
        day.toLocalDate() >= now.toLocalDate().minusDays(6) -> weekday
        day >= now.minusYears(1) -> date
        else -> dateWithYear
    }.format(day)

    /** Made again once the phone's language changed. */
    private fun formattersNow(): Formatters {
        val locale = Locale.getDefault()
        return formatters?.takeIf { it.locale == locale } ?: Formatters(locale).also { formatters = it }
    }
}
