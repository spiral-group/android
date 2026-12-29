/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * When a media was sent, for the viewer's title: "Today, 14:32", "Yesterday, 09:05", "3 November, 18:40", and the year
 * when it isn't this one (W10 § 6.1; iOS `Date.formattedViewerDay`).
 */
object MediaViewerDay {
    enum class Kind { Today, Yesterday, ThisYear, OtherYear }

    fun kind(sent: LocalDate, today: LocalDate): Kind = when {
        sent == today -> Kind.Today
        sent == today.minusDays(1) -> Kind.Yesterday
        sent.year == today.year -> Kind.ThisYear
        else -> Kind.OtherYear
    }

    /**
     * The title's day and time for a media sent at [sentMillis], seen at [nowMillis] in [zone]. [todayLabel] and [yesterdayLabel]
     * are the localised words, [dayMonthPattern] and [dayMonthYearPattern] the locale's patterns for a day and month ("d MMMM"),
     * with and without the year, and [timePattern] the locale's and the device's clock ("HH:mm" or "h:mm a").
     */
    @Suppress("LongParameterList")
    fun format(
        sentMillis: Long,
        nowMillis: Long,
        zone: ZoneId,
        locale: Locale,
        todayLabel: String,
        yesterdayLabel: String,
        dayMonthPattern: String,
        dayMonthYearPattern: String,
        timePattern: String,
    ): String {
        val sent = Instant.ofEpochMilli(sentMillis).atZone(zone)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val day = when (kind(sent.toLocalDate(), today)) {
            Kind.Today -> todayLabel
            Kind.Yesterday -> yesterdayLabel
            Kind.ThisYear -> MonthCase.ofPattern(dayMonthPattern, locale).format(sent)
            Kind.OtherYear -> MonthCase.ofPattern(dayMonthYearPattern, locale).format(sent)
        }
        val time = DateTimeFormatter.ofPattern(timePattern, locale).format(sent)
        return "$day, $time"
    }
}
