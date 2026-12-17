/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import android.content.res.Resources
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedTime
import io.element.android.libraries.spiralrules.feed.FeedTimeUnit
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * How long ago, in the words of the phone's language (W12 § 11.1): abbreviated on the card as iOS shows it, the operator's choice over
 * the narrow «5m». English is written out as iOS's («5 min ago», «1 day ago»: ICU's would be «5 min. ago»); other languages are ICU's
 * abbreviated forms, which match iOS's («5 хв тому»). Whole words for a screen reader.
 */
internal object FeedTimeWords {
    fun shown(resources: Resources, createdAt: Instant, now: Instant, locale: Locale): String {
        if (locale.language != Locale.ENGLISH.language) return format(createdAt, now, locale, RelativeDateTimeFormatter.Style.SHORT)
        val time = FeedTime.ofAge((now - createdAt).inWholeSeconds)
        val count = NumberFormat.getIntegerInstance(locale).format(time.count)
        val words = when (time.unit) {
            FeedTimeUnit.Second -> SpiralStrings.screen_feed_time_seconds_ago
            FeedTimeUnit.Minute -> SpiralStrings.screen_feed_time_minutes_ago
            FeedTimeUnit.Hour -> SpiralStrings.screen_feed_time_hours_ago
            FeedTimeUnit.Day -> if (time.count == 1) SpiralStrings.screen_feed_time_day_ago else SpiralStrings.screen_feed_time_days_ago
            FeedTimeUnit.Week -> SpiralStrings.screen_feed_time_weeks_ago
            FeedTimeUnit.Month -> SpiralStrings.screen_feed_time_months_ago
            FeedTimeUnit.Year -> SpiralStrings.screen_feed_time_years_ago
        }
        return resources.getString(words, count)
    }

    fun spoken(createdAt: Instant, now: Instant, locale: Locale): String = format(createdAt, now, locale, RelativeDateTimeFormatter.Style.LONG)

    private fun format(createdAt: Instant, now: Instant, locale: Locale, style: RelativeDateTimeFormatter.Style): String {
        val time = FeedTime.ofAge((now - createdAt).inWholeSeconds)
        val formatter = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null, style, android.icu.text.DisplayContext.CAPITALIZATION_NONE)
        // Numeric: "1 day ago", never "yesterday".
        return formatter.format(time.count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, time.unit.toRelativeUnit())
    }

    private fun FeedTimeUnit.toRelativeUnit() = when (this) {
        FeedTimeUnit.Second -> RelativeDateTimeFormatter.RelativeUnit.SECONDS
        FeedTimeUnit.Minute -> RelativeDateTimeFormatter.RelativeUnit.MINUTES
        FeedTimeUnit.Hour -> RelativeDateTimeFormatter.RelativeUnit.HOURS
        FeedTimeUnit.Day -> RelativeDateTimeFormatter.RelativeUnit.DAYS
        FeedTimeUnit.Week -> RelativeDateTimeFormatter.RelativeUnit.WEEKS
        FeedTimeUnit.Month -> RelativeDateTimeFormatter.RelativeUnit.MONTHS
        FeedTimeUnit.Year -> RelativeDateTimeFormatter.RelativeUnit.YEARS
    }
}

/** The phone's language as the screen shows it. */
@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/**
 * Now, for the times of a list: again on each return to the screen and once a minute while it shows, so a time's width may change, its
 * height never. A preview keeps [fixed].
 */
@Composable
internal fun rememberFeedNow(fixed: Instant? = null): Instant {
    val isPreview = LocalInspectionMode.current
    var now by remember { mutableStateOf(fixed ?: Clock.System.now()) }
    if (fixed != null || isPreview) return now
    LifecycleResumeEffect(Unit) {
        now = Clock.System.now()
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1.minutes)
            now = Clock.System.now()
        }
    }
    return now
}
