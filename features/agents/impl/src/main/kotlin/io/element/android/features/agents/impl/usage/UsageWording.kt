/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.rules.LimitDistance
import io.element.android.libraries.agents.api.rules.LimitPage
import io.element.android.libraries.agents.api.rules.LimitStatus
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant

/** A text of the AI limit's page: a key and its arguments, which the view puts into words in the app's language. */
@Immutable
sealed interface UsageText {
    data class Res(@StringRes val id: Int, val args: ImmutableList<UsageArg> = persistentListOf()) : UsageText

    /** An argument on its own: a period without its own words shows its days alone. */
    data class Alone(val arg: UsageArg) : UsageText

    /** Two sentences, a space between them. */
    data class Joined(val first: UsageText, val second: UsageText) : UsageText
}

@Immutable
sealed interface UsageArg {
    data class Text(val text: UsageText) : UsageArg

    /** The time of day in [zone], as the phone writes it. */
    data class Time(val at: Instant, val zone: ZoneId) : UsageArg

    /** Day and month in [zone]. */
    data class Date(val at: Instant, val zone: ZoneId) : UsageArg

    /** 0–1 fraction digits. */
    data class Percent(val value: Double) : UsageArg

    /** «9–15 November», UTC days. */
    data class Days(val first: LocalDate, val last: LocalDate) : UsageArg
}

/**
 * How the page words when the limit or a pause ends (W5 § 4.6): by distance in the person's [ZoneId], a weekday always as a
 * whole phrase of its own («on Monday», «until Monday»), never a formatted name, as each language declines it differently.
 */
internal object UsageWording {
    /** «This week · 9–15 November»; a period without its own words shows its days alone. */
    fun caption(page: LimitPage, period: UsagePeriod): UsageText {
        val days = UsageArg.Days(page.firstDay, page.lastDay)
        return if (period == UsagePeriod.Week) res(SpiralStrings.screen_agent_usage_this_week, days) else UsageText.Alone(days)
    }

    fun resetLine(resetsAt: Instant, now: Instant, zone: ZoneId): UsageText {
        val time = UsageArg.Time(resetsAt, zone)
        return when (LimitDistance.of(resetsAt, now, zone)) {
            LimitDistance.Today -> res(SpiralStrings.screen_agent_usage_resets_today, time)
            LimitDistance.Tomorrow -> res(SpiralStrings.screen_agent_usage_resets_tomorrow, time)
            LimitDistance.Weekday -> res(SpiralStrings.screen_agent_usage_resets_on_weekday, onWeekday(resetsAt, zone), time)
            LimitDistance.Date -> res(SpiralStrings.screen_agent_usage_resets_on_date, UsageArg.Date(resetsAt, zone), time)
        }
    }

    /** At the limit: when AI works again. */
    fun aiBackLine(resetsAt: Instant, now: Instant, zone: ZoneId): UsageText {
        val time = UsageArg.Time(resetsAt, zone)
        return when (LimitDistance.of(resetsAt, now, zone)) {
            LimitDistance.Today -> res(SpiralStrings.screen_agent_usage_ai_back_today, time)
            LimitDistance.Tomorrow -> res(SpiralStrings.screen_agent_usage_ai_back_tomorrow, time)
            LimitDistance.Weekday, LimitDistance.Date ->
                res(SpiralStrings.screen_agent_usage_ai_back_on, onWeekday(resetsAt, zone), UsageArg.Date(resetsAt, zone), time)
        }
    }

    /** A paused category's line; without a date it is off until changed. */
    fun pauseLine(pause: UsagePause, now: Instant, zone: ZoneId): UsageText {
        val until = pause.until ?: return res(SpiralStrings.screen_agent_usage_paused)
        val time = UsageArg.Time(until, zone)
        return when (LimitDistance.of(until, now, zone)) {
            LimitDistance.Today -> res(SpiralStrings.screen_agent_usage_paused_until_today, time)
            LimitDistance.Tomorrow -> res(SpiralStrings.screen_agent_usage_paused_until_tomorrow, time)
            LimitDistance.Weekday -> res(SpiralStrings.screen_agent_usage_paused_until_weekday, untilWeekday(until, zone), time)
            LimitDistance.Date -> res(SpiralStrings.screen_agent_usage_paused_until_date, UsageArg.Date(until, zone), time)
        }
    }

    /** «until Monday», short: what still works at the limit. */
    fun until(at: Instant, now: Instant, zone: ZoneId): UsageText = when (LimitDistance.of(at, now, zone)) {
        LimitDistance.Today -> res(SpiralStrings.screen_agent_usage_until_moment, UsageArg.Time(at, zone))
        LimitDistance.Tomorrow -> res(SpiralStrings.screen_agent_usage_until_tomorrow)
        LimitDistance.Weekday -> untilWeekday(at, zone).text
        LimitDistance.Date -> res(SpiralStrings.screen_agent_usage_until_moment, UsageArg.Date(at, zone))
    }

    /** Near the limit: what is left, then where most of it goes when any was used. */
    fun nearLine(near: LimitStatus.Near, period: UsagePeriod): UsageText {
        val left = UsageArg.Percent(near.leftPercent)
        val first = res(if (period == UsagePeriod.Week) SpiralStrings.screen_agent_usage_left_this_week else SpiralStrings.screen_agent_usage_left, left)
        return near.biggest?.let { UsageText.Joined(first, res(mostGoesTo(it))) } ?: first
    }

    /** A past week's day the limit ran out: its UTC weekday. */
    fun weekUsedUp(day: LocalDate): UsageText = res(SpiralStrings.screen_agent_usage_week_limit_used_up, UsageArg.Text(res(onWeekdayRes(day.dayOfWeek))))

    @StringRes
    fun categoryName(category: UsageCategory): Int = when (category) {
        UsageCategory.Messages -> SpiralStrings.screen_agent_usage_category_messages
        UsageCategory.RoomTools -> SpiralStrings.screen_agent_usage_category_room_tools
        UsageCategory.Posts -> SpiralStrings.screen_agent_usage_category_posts
        UsageCategory.Calls -> SpiralStrings.screen_agent_usage_category_calls
        UsageCategory.CallTranslation -> SpiralStrings.screen_agent_usage_category_call_translation
        UsageCategory.CallSummaries -> SpiralStrings.screen_agent_usage_category_call_summaries
        UsageCategory.Other -> SpiralStrings.screen_agent_usage_category_other
    }

    @StringRes
    private fun mostGoesTo(category: UsageCategory): Int = when (category) {
        UsageCategory.Messages -> SpiralStrings.screen_agent_usage_most_messages
        UsageCategory.RoomTools -> SpiralStrings.screen_agent_usage_most_room_tools
        UsageCategory.Posts -> SpiralStrings.screen_agent_usage_most_posts
        UsageCategory.Calls -> SpiralStrings.screen_agent_usage_most_calls
        UsageCategory.CallTranslation -> SpiralStrings.screen_agent_usage_most_call_translation
        UsageCategory.CallSummaries -> SpiralStrings.screen_agent_usage_most_call_summaries
        UsageCategory.Other -> SpiralStrings.screen_agent_usage_most_other
    }

    private fun onWeekday(at: Instant, zone: ZoneId) = UsageArg.Text(res(onWeekdayRes(at.dayIn(zone).dayOfWeek)))

    private fun untilWeekday(at: Instant, zone: ZoneId) = UsageArg.Text(res(untilWeekdayRes(at.dayIn(zone).dayOfWeek)))

    @StringRes
    private fun onWeekdayRes(day: DayOfWeek): Int = when (day) {
        DayOfWeek.MONDAY -> SpiralStrings.screen_agent_usage_on_monday
        DayOfWeek.TUESDAY -> SpiralStrings.screen_agent_usage_on_tuesday
        DayOfWeek.WEDNESDAY -> SpiralStrings.screen_agent_usage_on_wednesday
        DayOfWeek.THURSDAY -> SpiralStrings.screen_agent_usage_on_thursday
        DayOfWeek.FRIDAY -> SpiralStrings.screen_agent_usage_on_friday
        DayOfWeek.SATURDAY -> SpiralStrings.screen_agent_usage_on_saturday
        DayOfWeek.SUNDAY -> SpiralStrings.screen_agent_usage_on_sunday
    }

    @StringRes
    private fun untilWeekdayRes(day: DayOfWeek): Int = when (day) {
        DayOfWeek.MONDAY -> SpiralStrings.screen_agent_usage_until_monday
        DayOfWeek.TUESDAY -> SpiralStrings.screen_agent_usage_until_tuesday
        DayOfWeek.WEDNESDAY -> SpiralStrings.screen_agent_usage_until_wednesday
        DayOfWeek.THURSDAY -> SpiralStrings.screen_agent_usage_until_thursday
        DayOfWeek.FRIDAY -> SpiralStrings.screen_agent_usage_until_friday
        DayOfWeek.SATURDAY -> SpiralStrings.screen_agent_usage_until_saturday
        DayOfWeek.SUNDAY -> SpiralStrings.screen_agent_usage_until_sunday
    }

    private fun res(@StringRes id: Int, vararg args: UsageArg) = UsageText.Res(id, persistentListOf(*args))
}

internal fun Instant.dayIn(zone: ZoneId): LocalDate = java.time.Instant.ofEpochMilli(toEpochMilliseconds()).atZone(zone).toLocalDate()
