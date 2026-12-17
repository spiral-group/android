/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.mapping

import io.element.android.libraries.agentplatform.api.model.AgentUsageResponse
import io.element.android.libraries.agentplatform.api.model.UsageDayResponse
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsageDay
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.model.UsageShare
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.format.DateTimeParseException

internal fun AgentUsageResponse.toUsage() = AgentUsage(
    period = if (current.period == "week") UsagePeriod.Week else UsagePeriod.Other,
    startsAt = current.startsAt,
    resetsAt = current.resetsAt,
    usedPercent = current.usedPercent,
    isLimitReached = current.limitReached,
    shares = current.categories.map { share ->
        UsageShare(
            category = UsageCategory.of(share.category),
            usedPercent = share.usedPercent,
            pause = UsagePause(share.pauseUntil).takeIf { share.paused },
        )
    }.toImmutableList(),
    days = days.mapNotNull { it.toDay() }.toImmutableList(),
)

/** A day that isn't a date adds to no week. */
private fun UsageDayResponse.toDay(): UsageDay? = try {
    UsageDay(LocalDate.parse(date), usedPercent)
} catch (_: DateTimeParseException) {
    null
}
