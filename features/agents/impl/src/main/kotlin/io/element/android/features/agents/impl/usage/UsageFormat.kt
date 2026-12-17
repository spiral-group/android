/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Formatter
import java.util.Locale
import java.util.TimeZone

/** The words of a [UsageText] in the app's language. */
@Composable
internal fun UsageText.string(): String = when (this) {
    is UsageText.Res -> stringResource(id, *args.map { it.string() }.toTypedArray())
    is UsageText.Alone -> arg.string()
    is UsageText.Joined -> "${first.string()} ${second.string()}"
}

@Composable
private fun UsageArg.string(): String {
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    return when (this) {
        is UsageArg.Text -> text.string()
        // As the phone writes the time: 24 hours or not
        is UsageArg.Time -> DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone(zone) }.format(java.util.Date(at.toEpochMilliseconds()))
        is UsageArg.Date -> SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale)
            .apply { timeZone = TimeZone.getTimeZone(zone) }
            .format(java.util.Date(at.toEpochMilliseconds()))
        is UsageArg.Percent -> formatPercent(value, locale)
        is UsageArg.Days -> DateUtils.formatDateRange(
            context,
            Formatter(StringBuilder(), locale),
            first.utcNoon(),
            last.utcNoon(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR,
            "UTC",
        ).toString()
    }
}

@Composable
internal fun formatPercent(value: Double): String = formatPercent(value, LocalConfiguration.current.locales[0])

/** 0–1 fraction digits: «34 %», «12.5 %». */
internal fun formatPercent(value: Double, locale: Locale): String = NumberFormat.getPercentInstance(locale).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = 1
}.format(value / 100)

// Noon keeps a range of days off the midnight edges, where a day could count as its neighbour
private fun LocalDate.utcNoon(): Long = atTime(LocalTime.NOON).toInstant(ZoneOffset.UTC).toEpochMilli()
