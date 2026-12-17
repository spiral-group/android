/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import android.content.Context
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.SimpleDateFormat
import android.icu.util.TimeZone
import android.icu.util.ULocale
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.libraries.spiralrules.presence.PresencePolicy
import io.element.android.libraries.spiralrules.presence.PresenceText
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/**
 * The words of the line under a name (`UserPresence.statusText`): «online», «last seen 5 minutes ago», «last seen today at 14:32», in
 * [context]'s language, with the device's clock (12 or 24 hours, as the person set it) and the language's date format.
 */
fun PresenceText.toWords(context: Context): String {
    val resources = context.resources
    val locale = resources.configuration.locales[0]
    return when (this) {
        PresenceText.Paused -> resources.getString(SpiralStrings.screen_agents_paused)
        PresenceText.Online -> resources.getString(SpiralStrings.common_presence_online)
        PresenceText.JustNow -> resources.getString(SpiralStrings.common_presence_last_seen_just_now)
        is PresenceText.MinutesAgo -> {
            val ago = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale))
                .format(minutes.toDouble(), RelativeDateTimeFormatter.Direction.LAST, RelativeDateTimeFormatter.RelativeUnit.MINUTES)
            resources.getString(SpiralStrings.common_presence_last_seen_ago, ago)
        }
        is PresenceText.TodayAt -> resources.getString(SpiralStrings.common_presence_last_seen_today_at, time.inWords(context, locale))
        is PresenceText.YesterdayAt -> resources.getString(SpiralStrings.common_presence_last_seen_yesterday_at, time.inWords(context, locale))
        is PresenceText.OnDate -> resources.getString(SpiralStrings.common_presence_last_seen_on_date, date.inWords(withYear, locale))
        PresenceText.Recently -> resources.getString(SpiralStrings.common_presence_last_seen_recently)
        PresenceText.WithinWeek -> resources.getString(SpiralStrings.common_presence_last_seen_within_week)
        PresenceText.WithinMonth -> resources.getString(SpiralStrings.common_presence_last_seen_within_month)
        PresenceText.LongAgo -> resources.getString(SpiralStrings.common_presence_last_seen_long_ago)
    }
}

/**
 * The line under the name of the one person a screen is about, [user] (a direct chat's hero, a profile): [presence] in words, or a blank
 * line holding its place while it isn't known and when there is nothing to say (an agent that isn't online), so what is below never moves
 * once drawn. `null` where there is no line: nobody, oneself, and a bridge's puppet or bot.
 */
@Composable
fun presenceLine(user: UserId?, presence: Presence?): String? {
    if (user == null || !PresencePolicy.hasPresence(user.value)) return null
    return presenceWords(presence) ?: PRESENCE_PLACEHOLDER
}

/** The blank line [presenceLine] holds the place with; it says nothing. */
const val PRESENCE_PLACEHOLDER = " "

/** The line under a name for [presence], as words; `null` while it isn't known, or when there is nothing to say. Moves on each minute. */
@Composable
fun presenceWords(presence: Presence?): String? {
    val text = presenceText(presence)
    val context = LocalContext.current
    return text?.toWords(context)
}

/** The line under a name for [presence], as what to say; `null` while it isn't known, or when there is nothing to say. Moves on each minute. */
@Composable
fun presenceText(presence: Presence?): PresenceText? {
    val now = rememberPresenceNow()
    return presence?.let { PresenceText.of(it, now, ZoneId.systemDefault()) }
}

/** Now, again at the turn of each minute, so «last seen 1 minute ago» becomes «2 minutes ago» without a new answer. */
@Composable
private fun rememberPresenceNow(): Instant {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val intoMinute = Instant.now().toEpochMilli() % MINUTE_MILLIS
            delay((MINUTE_MILLIS - intoMinute).milliseconds)
            now = Instant.now()
        }
    }
    return now
}

private const val MINUTE_MILLIS = 60_000L

private fun LocalTime.inWords(context: Context, locale: Locale): String {
    val skeleton = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
    return format(skeleton, locale, atDate(EPOCH_DAY).toInstant(ZoneOffset.UTC))
}

private fun LocalDate.inWords(withYear: Boolean, locale: Locale): String =
    format(if (withYear) "dMMMMy" else "dMMMM", locale, atStartOfDay().toInstant(ZoneOffset.UTC))

/** ICU's own pattern for [skeleton] in [locale], whatever letters it uses (a day period «B», a stand-alone month). */
private fun format(skeleton: String, locale: Locale, at: Instant): String =
    SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), ULocale.forLocale(locale))
        .apply { timeZone = TimeZone.GMT_ZONE }
        .format(Date.from(at))

private val EPOCH_DAY: LocalDate = LocalDate.of(2000, 1, 1)
