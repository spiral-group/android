/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.dateformatter.impl

import android.text.format.DateFormat
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

class DateTimeFormatters(
    private val locale: Locale,
) {
    val onlyTimeFormatter: DateTimeFormatter by lazy {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    }

    val dateWithMonthAndYearFormatter: DateTimeFormatter by lazy {
        // AGENT-PLATFORM: the calendar's year; YYYY is the week's, and the last days of December said the next one
        val pattern = bestDateTimePattern("MMMM yyyy")
        DateTimeFormatter.ofPattern(pattern, locale)
    }

    val dateWithMonthFormatter: DateTimeFormatter by lazy {
        val pattern = bestDateTimePattern("d MMM")
        // AGENT-PLATFORM: the month in its case («26 груд.»), see MonthCase
        MonthCase.ofPattern(pattern, locale)
    }

    val dateWithDayFormatter: DateTimeFormatter by lazy {
        val pattern = bestDateTimePattern("EEEE")
        DateTimeFormatter.ofPattern(pattern, locale)
    }

    val dateWithYearFormatter: DateTimeFormatter by lazy {
        val pattern = bestDateTimePattern("dd.MM.yyyy")
        DateTimeFormatter.ofPattern(pattern, locale)
    }

    val dateWithFullFormatFormatter: DateTimeFormatter by lazy {
        // AGENT-PLATFORM: the month in its case («26 грудня»), see MonthCase
        MonthCase.ofLocalized(FormatStyle.LONG, time = null, locale)
    }

    val dateWithFullFormatNoYearFormatter: DateTimeFormatter by lazy {
        val pattern = DateFormat.getBestDateTimePattern(locale, "EEEE d MMMM") ?: "EEEE d MMMM"
        // AGENT-PLATFORM: the month in its case («26 грудня»), see MonthCase
        MonthCase.ofPattern(pattern, locale)
    }

    private fun bestDateTimePattern(pattern: String): String {
        return DateFormat.getBestDateTimePattern(locale, pattern) ?: pattern
    }
}
