/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import java.time.LocalDate
import kotlin.time.Instant

/** What the AI limit's use is split into, in the order the app lists equal ones. */
@Immutable
enum class UsageCategory(val wire: String) {
    Messages("messages"),
    RoomTools("room_tools"),
    Posts("posts"),
    Calls("calls"),
    CallTranslation("call_translation"),
    CallSummaries("call_summaries"),

    /** Also every one newer than this build. */
    Other("other");

    companion object {
        fun of(wire: String): UsageCategory = entries.firstOrNull { it.wire == wire } ?: Other
    }
}

@Immutable
enum class UsagePeriod {
    Week,

    /** A day, or one newer than this build. */
    Other,
}

/** @property until when it lifts; `null` while the category is off for good. */
@Immutable
data class UsagePause(val until: Instant?)

@Immutable
data class UsageShare(
    val category: UsageCategory,
    val usedPercent: Double,
    val pause: UsagePause?,
)

/** A UTC day's share of the limit. */
@Immutable
data class UsageDay(
    val date: LocalDate,
    val usedPercent: Double,
)

@Immutable
data class AgentUsage(
    val period: UsagePeriod,
    val startsAt: Instant,
    val resetsAt: Instant,
    /** Past 100 when a call ran over. */
    val usedPercent: Double,
    /** The server's word, not 100 %. */
    val isLimitReached: Boolean,
    val shares: ImmutableList<UsageShare>,
    val days: ImmutableList<UsageDay>,
)
