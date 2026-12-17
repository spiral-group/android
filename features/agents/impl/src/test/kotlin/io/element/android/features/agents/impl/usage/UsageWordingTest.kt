/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.rules.LimitPage
import io.element.android.libraries.agents.api.rules.LimitStatus
import io.element.android.libraries.agents.test.anAgentUsage
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Instant

class UsageWordingTest {
    private val kyiv = ZoneId.of("Europe/Kyiv")

    /** Wednesday 25 November 2026, 12:00 in Kyiv. */
    private val now = Instant.parse("2026-11-25T10:00:00Z")

    @Test
    fun `a reset within the week names its weekday as a whole phrase, with the time`() {
        val monday = Instant.parse("2026-11-30T00:00:00Z")
        assertThat(UsageWording.resetLine(monday, now, kyiv)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_resets_on_weekday, weekday(SpiralStrings.screen_agent_usage_on_monday), UsageArg.Time(monday, kyiv))
        )
    }

    @Test
    fun `today and tomorrow are the person's days, not UTC's`() {
        // 01:30 on Thursday in Kyiv, still Wednesday in UTC
        val night = Instant.parse("2026-11-25T23:30:00Z")
        assertThat(UsageWording.resetLine(night, now, kyiv)).isEqualTo(text(SpiralStrings.screen_agent_usage_resets_tomorrow, UsageArg.Time(night, kyiv)))
        assertThat(UsageWording.resetLine(night, now, ZoneOffset.UTC)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_resets_today, UsageArg.Time(night, ZoneOffset.UTC))
        )
    }

    @Test
    fun `a moment a week or more away, or already past, is named by its date`() {
        val later = Instant.parse("2026-12-03T10:00:00Z")
        val past = Instant.parse("2026-11-25T09:00:00Z")
        assertThat(UsageWording.resetLine(later, now, kyiv)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_resets_on_date, UsageArg.Date(later, kyiv), UsageArg.Time(later, kyiv))
        )
        assertThat(UsageWording.resetLine(past, now, kyiv)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_resets_on_date, UsageArg.Date(past, kyiv), UsageArg.Time(past, kyiv))
        )
    }

    @Test
    fun `at the limit AI is back on a weekday and a date`() {
        val monday = Instant.parse("2026-11-30T00:00:00Z")
        assertThat(UsageWording.aiBackLine(monday, now, kyiv)).isEqualTo(
            text(
                SpiralStrings.screen_agent_usage_ai_back_on,
                weekday(SpiralStrings.screen_agent_usage_on_monday),
                UsageArg.Date(monday, kyiv),
                UsageArg.Time(monday, kyiv),
            )
        )
        val tonight = Instant.parse("2026-11-25T20:00:00Z")
        assertThat(UsageWording.aiBackLine(tonight, now, kyiv)).isEqualTo(text(SpiralStrings.screen_agent_usage_ai_back_today, UsageArg.Time(tonight, kyiv)))
    }

    @Test
    fun `a pause without a date is off until changed, with one it says until when`() {
        val monday = Instant.parse("2026-11-30T00:00:00Z")
        assertThat(UsageWording.pauseLine(UsagePause(null), now, kyiv)).isEqualTo(text(SpiralStrings.screen_agent_usage_paused))
        assertThat(UsageWording.pauseLine(UsagePause(monday), now, kyiv)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_paused_until_weekday, weekday(SpiralStrings.screen_agent_usage_until_monday), UsageArg.Time(monday, kyiv))
        )
        assertThat(UsageWording.until(monday, now, kyiv)).isEqualTo(text(SpiralStrings.screen_agent_usage_until_monday))
        assertThat(UsageWording.until(Instant.parse("2026-11-26T10:00:00Z"), now, kyiv)).isEqualTo(text(SpiralStrings.screen_agent_usage_until_tomorrow))
    }

    @Test
    fun `near the limit says what is left, then where most of it goes when any was used`() {
        assertThat(UsageWording.nearLine(LimitStatus.Near(15.0, UsageCategory.Calls), UsagePeriod.Week)).isEqualTo(
            UsageText.Joined(
                text(SpiralStrings.screen_agent_usage_left_this_week, UsageArg.Percent(15.0)),
                text(SpiralStrings.screen_agent_usage_most_calls),
            )
        )
        assertThat(UsageWording.nearLine(LimitStatus.Near(10.0, null), UsagePeriod.Other)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_left, UsageArg.Percent(10.0))
        )
    }

    @Test
    fun `a week's caption has its words, another period its days alone`() {
        val week = LimitPage.of(anAgentUsage())
        assertThat(UsageWording.caption(week, UsagePeriod.Week)).isEqualTo(
            text(SpiralStrings.screen_agent_usage_this_week, UsageArg.Days(LocalDate.parse("2026-11-23"), LocalDate.parse("2026-11-29")))
        )
        val day = LimitPage.of(anAgentUsage(period = UsagePeriod.Other, resetsAt = Instant.parse("2026-11-24T00:00:00Z")))
        assertThat(
            UsageWording.caption(day, UsagePeriod.Other)
        ).isEqualTo(UsageText.Alone(UsageArg.Days(LocalDate.parse("2026-11-23"), LocalDate.parse("2026-11-23"))))
    }

    @Test
    fun `a past week ran out on its weekday`() {
        assertThat(UsageWording.weekUsedUp(LocalDate.parse("2026-11-12"))).isEqualTo(
            text(SpiralStrings.screen_agent_usage_week_limit_used_up, weekday(SpiralStrings.screen_agent_usage_on_thursday))
        )
    }

    private fun weekday(id: Int) = UsageArg.Text(text(id))

    private fun text(id: Int, vararg args: UsageArg) = UsageText.Res(id, persistentListOf(*args))
}
