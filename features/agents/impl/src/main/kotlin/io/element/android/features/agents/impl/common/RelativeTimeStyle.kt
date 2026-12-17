/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** How long ago, or how soon, in words (W5 § 3): «5 min. ago», «in 23 hours». */
internal enum class RelativeTimeStyle {
    /** A list's: abbreviated, and a time ahead of the clock reads as now. */
    Short,

    /** A card's row: whole words, and the future is the future. */
    Full,
}

/** [time] against [now], in the screen's language. The device's clock only says how long; it decides nothing. */
@Composable
internal fun relativeTime(time: Instant, now: Instant, style: RelativeTimeStyle = RelativeTimeStyle.Short): String {
    // Read from the configuration, so a change of language recomposes
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale, style) {
        RelativeDateTimeFormatter.getInstance(
            ULocale.forLocale(locale),
            null,
            if (style == RelativeTimeStyle.Short) RelativeDateTimeFormatter.Style.SHORT else RelativeDateTimeFormatter.Style.LONG,
            DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE,
        )
    }
    return formatRelativeTime(formatter, time, now, style)
}

internal fun formatRelativeTime(formatter: RelativeDateTimeFormatter, time: Instant, now: Instant, style: RelativeTimeStyle): String {
    val isFuture = time > now && style == RelativeTimeStyle.Full
    val span: Duration = if (isFuture) time - now else (now - time).coerceAtLeast(Duration.ZERO)
    if (span < 1.minutes) {
        return formatter.format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
    }
    val direction = if (isFuture) RelativeDateTimeFormatter.Direction.NEXT else RelativeDateTimeFormatter.Direction.LAST
    val (count, unit) = when {
        span < 1.hours -> span.inWholeMinutes to RelativeDateTimeFormatter.RelativeUnit.MINUTES
        span < 1.days -> span.inWholeHours to RelativeDateTimeFormatter.RelativeUnit.HOURS
        span < 7.days -> span.inWholeDays to RelativeDateTimeFormatter.RelativeUnit.DAYS
        span < 30.days -> span.inWholeDays / 7 to RelativeDateTimeFormatter.RelativeUnit.WEEKS
        span < 365.days -> span.inWholeDays / 30 to RelativeDateTimeFormatter.RelativeUnit.MONTHS
        else -> span.inWholeDays / 365 to RelativeDateTimeFormatter.RelativeUnit.YEARS
    }
    return formatter.format(count.toDouble(), direction, unit)
}
