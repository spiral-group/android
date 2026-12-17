/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsageDay
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.model.UsageShare
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.time.Instant

class LimitPageTest {
    @Test
    fun `the usage vectors`() {
        val vectors = vectors("usage.json", "eea07cc227d7000a2c2bd791cc030f3d93b0d9e1f7f0893c831077be9af5bffc")
        for (vector in vectors) {
            vector.text("status")?.let { assertStatus(vector, it) }
            (vector["order"] as? JsonArray)?.let { order ->
                val rows = LimitPage.of(vector.usage()).rows.map { it.category.wire }
                assertWithMessage("order of $vector").that(rows).isEqualTo(order.map { (it as JsonPrimitive).content })
            }
            vector.text("now")?.let { now ->
                val distance = LimitDistance.of(resetsAt, instant(now), ZoneOffset.UTC)
                assertWithMessage("distance of $vector").that(distance.name.lowercase()).isEqualTo(vector.text("distance"))
            }
        }
        assertWithMessage("vectors").that(vectors).hasSize(12)
    }

    private fun assertStatus(vector: JsonObject, expected: String) {
        val page = LimitPage.of(vector.usage())
        when (val status = page.status) {
            LimitStatus.Normal -> assertWithMessage("$vector").that("normal").isEqualTo(expected)
            LimitStatus.Reached -> assertWithMessage("$vector").that("reached").isEqualTo(expected)
            is LimitStatus.Near -> {
                assertWithMessage("$vector").that("near").isEqualTo(expected)
                assertWithMessage("left of $vector").that(status.leftPercent).isEqualTo(vector.number("left"))
                assertWithMessage("biggest of $vector").that(status.biggest?.wire).isEqualTo(vector.text("biggest"))
            }
        }
        if (vector.text("pauseKind") == "earlier") {
            assertWithMessage("pauses of $vector").that(page.rows.mapNotNull { it.pause }.single()).isInstanceOf(LimitPause.Earlier::class.java)
        }
    }

    @Test
    fun `an unknown category is other, its shares are added and its pause is kept`() {
        val page = LimitPage.of(
            aUsage(
                shares = persistentListOf(
                    UsageShare(UsageCategory.of("made_up"), 2.0, null),
                    UsageShare(UsageCategory.of("other"), 3.0, UsagePause(null)),
                    UsageShare(UsageCategory.Calls, 4.0, null),
                )
            )
        )
        assertThat(page.rows).containsExactly(
            LimitRow(UsageCategory.Other, 5.0, LimitPause.Active(UsagePause(null))),
            LimitRow(UsageCategory.Calls, 4.0, null),
        ).inOrder()
    }

    @Test
    fun `a week is Monday to Sunday in UTC, and the past ones are summed`() {
        val page = LimitPage.of(
            aUsage(
                // A reset in the week doesn't move the week.
                startsAt = instant("2026-11-11T10:00Z"),
                days = persistentListOf(
                    UsageDay(LocalDate.parse("2026-11-11"), 5.0),
                    UsageDay(LocalDate.parse("2026-11-08"), 70.0),
                    UsageDay(LocalDate.parse("2026-11-03"), 40.0),
                    UsageDay(LocalDate.parse("2026-11-01"), 10.0),
                    UsageDay(LocalDate.parse("2026-10-30"), 0.0),
                    UsageDay(LocalDate.parse("2026-10-20"), 0.0),
                )
            )
        )
        assertThat(page.firstDay).isEqualTo(LocalDate.parse("2026-11-09"))
        assertThat(page.lastDay).isEqualTo(LocalDate.parse("2026-11-15"))
        assertThat(page.pastWeeks).containsExactly(
            PastWeek(LocalDate.parse("2026-11-03"), LocalDate.parse("2026-11-08"), 110.0, LocalDate.parse("2026-11-08")),
            PastWeek(LocalDate.parse("2026-10-30"), LocalDate.parse("2026-11-01"), 10.0, null),
        ).inOrder()
    }

    @Test
    fun `another period has its own days and no weeks`() {
        val page = LimitPage.of(
            aUsage(
                period = UsagePeriod.Other,
                startsAt = instant("2026-11-15T00:00Z"),
                days = persistentListOf(UsageDay(LocalDate.parse("2026-11-01"), 10.0)),
            )
        )
        assertThat(page.firstDay).isEqualTo(LocalDate.parse("2026-11-15"))
        assertThat(page.lastDay).isEqualTo(LocalDate.parse("2026-11-15"))
        assertThat(page.pastWeeks).isEmpty()
    }

    private fun JsonObject.usage(): AgentUsage {
        val paused = (get("paused") as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
        return aUsage(
            usedPercent = number("used") ?: 0.0,
            isLimitReached = flag("reached") ?: false,
            shares = (get("cats") as? JsonObject).orEmpty().map { (category, share) ->
                UsageShare(UsageCategory.of(category), (share as JsonPrimitive).double, UsagePause(null).takeIf { category in paused })
            }.toImmutableList(),
        )
    }

    private fun aUsage(
        period: UsagePeriod = UsagePeriod.Week,
        startsAt: Instant = instant("2026-11-09T00:00Z"),
        usedPercent: Double = 0.0,
        isLimitReached: Boolean = false,
        shares: ImmutableList<UsageShare> = persistentListOf(),
        days: ImmutableList<UsageDay> = persistentListOf(),
    ) = AgentUsage(period, startsAt, resetsAt, usedPercent, isLimitReached, shares, days)

    private val resetsAt = instant("2026-11-16T00:00Z")

    private fun instant(minutes: String) = Instant.parse(minutes.replace("Z", ":00Z"))
}
