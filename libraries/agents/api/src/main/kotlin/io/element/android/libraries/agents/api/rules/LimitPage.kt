/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsageDay
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.model.UsageShare
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Immutable
sealed interface LimitStatus {
    data object Normal : LimitStatus

    /** With the category that takes most, when any was used. */
    data class Near(val leftPercent: Double, val biggest: UsageCategory?) : LimitStatus

    data object Reached : LimitStatus
}

@Immutable
sealed interface LimitPause {
    val pause: UsagePause

    /** The category waits while the rest works. */
    data class Active(override val pause: UsagePause) : LimitPause

    /** The whole limit was reached since, so the line is grey and without its icon. */
    data class Earlier(override val pause: UsagePause) : LimitPause
}

@Immutable
data class LimitRow(
    val category: UsageCategory,
    val usedPercent: Double,
    val pause: LimitPause?,
)

/** A calendar week, Monday to Sunday in UTC, before the current one; the oldest can start late. */
@Immutable
data class PastWeek(
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val usedPercent: Double,
    /** The day its running sum reached the limit. */
    val usedUpOn: LocalDate?,
)

/** What the AI limit's page shows (W5 § 4.6), worked out of one read. */
@Immutable
data class LimitPage(
    val status: LimitStatus,
    val rows: ImmutableList<LimitRow>,
    /** The window's first and last UTC day. */
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    /** Newest first; only a week has any. */
    val pastWeeks: ImmutableList<PastWeek>,
) {
    companion object {
        fun of(usage: AgentUsage): LimitPage {
            val status = limitStatus(usage)
            val shares = sortedShares(usage.shares)
            val startDay = usage.startsAt.utcDay()
            val isWeek = usage.period == UsagePeriod.Week
            val firstDay = if (isWeek) startDay.monday() else startDay
            return LimitPage(
                status = status,
                rows = shares.map { share ->
                    LimitRow(
                        category = share.category,
                        usedPercent = share.usedPercent,
                        pause = share.pause?.let { if (status == LimitStatus.Reached) LimitPause.Earlier(it) else LimitPause.Active(it) },
                    )
                }.toImmutableList(),
                firstDay = firstDay,
                lastDay = if (isWeek) firstDay.plusDays(DAYS_TO_SUNDAY) else (usage.resetsAt - 1.seconds).utcDay(),
                pastWeeks = if (isWeek) pastWeeks(usage.days, before = firstDay) else persistentListOf(),
            )
        }
    }
}

/** Where a moment is from now, in the person's time zone. A past one is named by its date: "today" would go stale. */
@Immutable
enum class LimitDistance {
    Today,
    Tomorrow,
    Weekday,
    Date;

    companion object {
        fun of(moment: Instant, now: Instant, zone: ZoneId): LimitDistance {
            if (moment < now) return Date
            val days = ChronoUnit.DAYS.between(now.day(zone), moment.day(zone))
            return when {
                days <= 0 -> Today
                days == 1L -> Tomorrow
                days <= LAST_DAY_BY_WEEKDAY -> Weekday
                else -> Date
            }
        }
    }
}

internal fun limitStatus(usage: AgentUsage): LimitStatus = when {
    usage.isLimitReached -> LimitStatus.Reached
    usage.usedPercent >= NEAR_PERCENT -> LimitStatus.Near(
        leftPercent = (WHOLE_PERCENT - usage.usedPercent).coerceAtLeast(0.0),
        biggest = sortedShares(usage.shares).firstOrNull { it.usedPercent > 0 }?.category,
    )
    else -> LimitStatus.Normal
}

/** Largest first, equal ones in the categories' order. One with no use shows only when paused. Several of one category are one. */
internal fun sortedShares(shares: List<UsageShare>): List<UsageShare> = shares
    .groupBy { it.category }
    .map { (category, same) -> UsageShare(category, same.sumOf { it.usedPercent }, same.firstNotNullOfOrNull { it.pause }) }
    .filter { it.usedPercent > 0 || it.pause != null }
    .sortedWith(compareByDescending<UsageShare> { it.usedPercent }.thenBy { it.category })

/** Weeks without use before the first used one are left out: a new agent's page lists no empty weeks. */
private fun pastWeeks(days: List<UsageDay>, before: LocalDate): ImmutableList<PastWeek> = days
    .filter { it.date < before }
    .groupBy { it.date.monday() }
    .toSortedMap(reverseOrder())
    .map { (monday, week) ->
        val sorted = week.sortedBy { it.date }
        var total = 0.0
        var usedUpOn: LocalDate? = null
        for (day in sorted) {
            total += day.usedPercent
            if (usedUpOn == null && total >= WHOLE_PERCENT) usedUpOn = day.date
        }
        PastWeek(
            firstDay = sorted.first().date,
            lastDay = maxOf(sorted.last().date, monday.plusDays(DAYS_TO_SUNDAY)),
            usedPercent = total,
            usedUpOn = usedUpOn,
        )
    }
    .dropLastWhile { it.usedPercent == 0.0 }
    .toImmutableList()

private fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

private fun Instant.utcDay(): LocalDate = day(ZoneOffset.UTC)

private fun Instant.day(zone: ZoneId): LocalDate = java.time.Instant.ofEpochMilli(toEpochMilliseconds()).atZone(zone).toLocalDate()

private const val NEAR_PERCENT = 85.0
private const val WHOLE_PERCENT = 100.0
private const val DAYS_TO_SUNDAY = 6L

/** The last day a weekday's name still tells. */
private const val LAST_DAY_BY_WEEKDAY = 6L
