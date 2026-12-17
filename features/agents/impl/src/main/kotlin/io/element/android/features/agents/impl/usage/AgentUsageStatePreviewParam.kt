/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsageDay
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.model.UsageShare
import io.element.android.libraries.agents.api.rules.LimitPage
import io.element.android.libraries.architecture.AsyncData
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import kotlin.time.Instant

internal class AgentUsageStatePreviewParam : PreviewParameterProvider<AgentUsageState> {
    private val reset = Instant.parse("2026-11-30T00:00:00Z")

    override val values = sequenceOf(
        anAgentUsageState(usage(34.0, Messages to 18.0, RoomTools to 7.0, Calls to 5.0, CallTranslation to 3.0, Posts to 1.0)),
        // Near: what is left and where most goes
        anAgentUsageState(usage(85.0, CallTranslation to 38.0, Calls to 22.0, Messages to 17.0, RoomTools to 6.0, Posts to 2.0)),
        // Reached: what still works
        anAgentUsageState(usage(100.0, CallTranslation to 38.0, Messages to 30.0, Calls to 22.0, RoomTools to 8.0, Posts to 2.0, isReached = true)),
        // A category paused while the rest works, and one off until changed
        anAgentUsageState(usage(47.0, RoomTools to 30.0, Messages to 11.0, Calls to 4.0, pauses = mapOf(
            RoomTools to UsagePause(reset),
            Posts to UsagePause(null)
        ))),
        // Paused, then the whole limit ran out: the pause line grey, without its icon
        anAgentUsageState(usage(100.0, RoomTools to 30.0, Messages to 70.0, isReached = true, pauses = mapOf(RoomTools to UsagePause(reset)))),
        // A new agent: nothing used, no past weeks
        anAgentUsageState(usage(0.0, history = false)),
        // A day's limit: its day alone, no past weeks
        anAgentUsageState(usage(12.5, Messages to 12.5, period = UsagePeriod.Other)),
        anAgentUsageState(AsyncData.Loading()),
        anAgentUsageState(AsyncData.Failure(IllegalStateException("The agent's AI use couldn't be read"))),
    )

    private fun usage(
        percent: Double,
        vararg shares: Pair<UsageCategory, Double>,
        isReached: Boolean = false,
        pauses: Map<UsageCategory, UsagePause> = emptyMap(),
        period: UsagePeriod = UsagePeriod.Week,
        history: Boolean = true,
    ): AsyncData<UsagePage> {
        val usage = AgentUsage(
            period = period,
            startsAt = Instant.parse("2026-11-23T00:00:00Z"),
            resetsAt = if (period == UsagePeriod.Week) reset else Instant.parse("2026-11-24T00:00:00Z"),
            usedPercent = percent,
            isLimitReached = isReached,
            shares = (shares.map { (category, used) -> UsageShare(category, used, pauses[category]) } +
                pauses.filterKeys { key -> shares.none { it.first == key } }.map { (category, pause) -> UsageShare(category, 0.0, pause) })
                .toImmutableList(),
            days = if (history) pastDays() else emptyList<UsageDay>().toImmutableList(),
        )
        return AsyncData.Success(UsagePage(usage, LimitPage.of(usage)))
    }

    /** Two past weeks: one ran out on its Thursday. */
    private fun pastDays() = (listOf(30.0, 25.0, 20.0, 30.0, 0.0, 0.0, 0.0) + listOf(5.0, 10.0, 8.0, 7.0, 6.0, 4.0, 2.0))
        .mapIndexed { index, used -> UsageDay(LocalDate.parse("2026-11-09").plusDays(index.toLong()), used) }
        .toImmutableList()

    private companion object {
        val Messages = UsageCategory.Messages
        val RoomTools = UsageCategory.RoomTools
        val Posts = UsageCategory.Posts
        val Calls = UsageCategory.Calls
        val CallTranslation = UsageCategory.CallTranslation
    }
}

internal fun anAgentUsageState(usage: AsyncData<UsagePage>) = AgentUsageState(
    usage = usage,
    // Wednesday before the reset: "on Monday"
    now = Instant.parse("2026-11-25T10:00:00Z"),
    line = null,
    eventSink = {},
)
