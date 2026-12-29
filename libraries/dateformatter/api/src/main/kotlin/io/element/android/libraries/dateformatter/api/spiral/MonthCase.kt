/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.dateformatter.api.spiral

import java.text.DateFormatSymbols
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * Dates whose month has its case, «26 грудня». The `java.time` in the app is the copy built into it for old phones, and that one says
 * «26 грудень», in Russian, Polish and Czech too; the phone's own `java.text` has the cases. So the months' names are the phone's and the
 * rest of a date stays as it was. Every date with a day beside a month's name is made here, never with [DateTimeFormatter.ofPattern] or
 * [DateTimeFormatter.ofLocalizedDate]. A test on the computer sees the good `java.time`: MonthCaseOnDeviceTest is the one that can tell.
 */
object MonthCase {
    /** [pattern] as [DateTimeFormatter.ofPattern] takes it. */
    fun ofPattern(pattern: String, locale: Locale): DateTimeFormatter {
        val builder = DateTimeFormatterBuilder()
        val symbols = DateFormatSymbols.getInstance(locale)
        for (part in parts(pattern)) {
            when (part) {
                "MMMM" -> builder.appendText(ChronoField.MONTH_OF_YEAR, symbols.months.byNumber())
                "MMM" -> builder.appendText(ChronoField.MONTH_OF_YEAR, symbols.shortMonths.byNumber())
                else -> builder.appendPattern(part)
            }
        }
        return builder.toFormatter(locale)
    }

    /** The language's own date, with its time when [time] is given, as [DateTimeFormatter.ofLocalizedDateTime] has them. */
    fun ofLocalized(date: FormatStyle, time: FormatStyle?, locale: Locale): DateTimeFormatter =
        ofPattern(DateTimeFormatterBuilder.getLocalizedDateTimePattern(date, time, IsoChronology.INSTANCE, locale), locale)

    /** The runs of M apart from the rest, a quoted word's M left in its word. */
    private fun parts(pattern: String): List<String> = buildList {
        val rest = StringBuilder()
        var isQuoted = false
        var at = 0
        while (at < pattern.length) {
            val end = if (pattern[at] == 'M' && !isQuoted) pattern.indexOfFirstFrom(at) { it != 'M' } else at + 1
            val run = pattern.substring(at, end)
            if (run == "MMM" || run == "MMMM") {
                if (rest.isNotEmpty()) add(rest.toString())
                rest.clear()
                add(run)
            } else {
                rest.append(run)
            }
            if (run == "'") isQuoted = !isQuoted
            at = end
        }
        if (rest.isNotEmpty()) add(rest.toString())
    }

    private inline fun String.indexOfFirstFrom(start: Int, predicate: (Char) -> Boolean): Int =
        (start until length).firstOrNull { predicate(this[it]) } ?: length

    /** The twelve, by the number a month has in `java.time`; `java.text` keeps an empty thirteenth. */
    private fun Array<String>.byNumber(): Map<Long, String> = take(12).withIndex().associate { (index, name) -> index + 1L to name }
}
