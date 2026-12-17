/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.timeline.SeenRows.Item
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test

class SeenRowsTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the rows of W3`() {
        for (vector in objectVectors("seen_rows", count = 48)) {
            val name = checkNotNull(vector.textOrNull("name"))
            val seen = SeenRows(ME)
            val steps = vector.getValue("steps").jsonArray.map { it.jsonObject }
            check(steps.all { it.keys.single { key -> key !in STEP_DETAILS } in STEPS }) { "A step of $name is unknown" }
            steps.forEach { step(name, seen, it) }
            check(vector.keys.all { it in RESULTS }) { "A result of $name is unknown" }
            vector["expect"]?.let { expected ->
                val items = items(vector.getValue("place"))
                val placed = seen.placeMarker(items, vector.longOrNull("rowLessSentAt"))
                expect.withMessage(name).that(placed).isEqualTo((items - Item.Marker).withMarkerAs(expected.jsonArray))
            }
            if ("newestSeen" in vector) {
                expect.withMessage(name).that(seen.newestSeenRow?.eventId).isEqualTo(vector.textOrNull("newestSeen"))
            }
            for (fullyRead in vector.value("fullyRead").asObjects()) {
                expect.withMessage(name).that(seen.fullyReadTarget(fullyRead.textOrNull("from"), fullyRead.longOrNull("sentAt")))
                    .isEqualTo(fullyRead.textOrNull("target"))
            }
            for (among in vector.value("among").asObjects()) {
                expect.withMessage(name).that(seen.isAmongRows(checkNotNull(among.longOrNull("sentAt")), among.flag("start"))).isEqualTo(among.flag("is"))
            }
        }
    }

    private fun step(name: String, seen: SeenRows, step: JsonObject) {
        step["load"]?.let { seen.noteBuild(rows(it), moments.getValue("scrolledUp"), isSwitching = false) }
        step["build"]?.let { build ->
            val moment = moments.getValue(checkNotNull(step.textOrNull("moment")))
            val arrivals = seen.noteBuild(rows(build), moment, isSwitching = step.flag("switching"))
            val expected = step["arrivals"]?.jsonObject ?: return@let
            expect.withMessage(name).that(arrivals).isEqualTo(
                Arrivals(
                    hasOwnRow = expected.flag("own"),
                    hasRowFromOthers = expected.flag("others"),
                    isTimelineReplaced = expected.flag("replaced"),
                    firstRowMissedAtEnd = expected.textOrNull("missedAtEnd")?.let(::rowId),
                )
            )
        }
        step.textOrNull("onScreen")?.let { seen.noteOnScreen(if (it == "M") "marker" else checkNotNull(row(it)).id) }
        if (step.flag("endVisit")) seen.endVisit()
    }

    /** The items with the marker where [expected], which has the rows' numbers alone, has it. */
    private fun List<Item>.withMarkerAs(expected: JsonArray): List<Item> {
        val names = expected.map { it.jsonPrimitive.content }
        assertThat(names.filter { it != "M" }.map(::rowId)).isEqualTo(map { (it as Item.Event).row.id })
        val marker = names.indexOf("M")
        return if (marker < 0) this else take(marker) + Item.Marker + drop(marker)
    }

    private fun items(element: JsonElement): List<Item> = element.jsonArray.map { item ->
        if (item is JsonArray) Item.Fold(rows(item)) else row(item.jsonPrimitive.content)?.let(Item::Event) ?: Item.Marker
    }

    private fun rows(element: JsonElement): List<SeenRow> = element.jsonArray.flatMap { item ->
        if (item is JsonArray) rows(item) else listOfNotNull(row(item.jsonPrimitive.content))
    }

    /** Null for the marker. */
    private fun row(notation: String): SeenRow? {
        if (notation == "M") return null
        val (number, kind, time) = checkNotNull(Regex("(\\d+)([mest]?)(?:@(\\d+))?").matchEntire(notation)) { notation }.destructured
        return SeenRow(
            id = rowId(number),
            eventId = "$$number".takeIf { kind != "e" },
            senderId = when (kind) {
                "m", "e" -> ME
                "t" -> "@assistant-me:h"
                else -> "@other:h"
            },
            timestamp = time.ifEmpty { "${1000 + number.toLong()}" }.toLong(),
            isToolChangeByMe = kind == "t",
        )
    }

    private fun rowId(number: String) = "row-$number"

    private fun JsonElement?.asObjects(): List<JsonObject> = when (this) {
        null -> emptyList()
        is JsonArray -> map { it.jsonObject }
        else -> listOf(jsonObject)
    }

    @Test
    fun `the same rows again add nothing`() {
        val seen = SeenRows(ME)
        val rows = listOf("1", "2", "3m").mapNotNull(::row)
        seen.noteBuild(rows.take(1), moments.getValue("scrolledUp"), isSwitching = false)
        assertThat(seen.noteBuild(rows, moments.getValue("awayAtEnd"), isSwitching = false).hasOwnRow).isTrue()
        assertThat(seen.noteBuild(rows, moments.getValue("awayAtEnd"), isSwitching = false)).isEqualTo(Arrivals())
    }

    @Test
    fun `days and folds are placed around`() {
        val seen = SeenRows(ME)
        val rows = listOf("1", "2s", "3s", "4").mapNotNull(::row)
        val day = Item.Virtual("day")
        seen.noteBuild(rows.take(1), moments.getValue("watching"), isSwitching = false)
        seen.noteBuild(rows.take(3), moments.getValue("watching"), isSwitching = false)
        seen.noteBuild(rows, moments.getValue("scrolledUp"), isSwitching = false)
        val fold = Item.Fold(rows.subList(1, 3))
        val items = listOf(day, Item.Event(rows[0]), Item.Marker, fold, day, Item.Event(rows[3]))
        assertThat(seen.placeMarker(items, rowLessSentAt = null))
            .containsExactly(day, Item.Event(rows[0]), fold, day, Item.Marker, Item.Event(rows[3]))
            .inOrder()
    }

    @Test
    fun `a row on screen is further only once`() {
        val seen = SeenRows(ME)
        seen.noteBuild(listOf("1", "2").mapNotNull(::row), moments.getValue("scrolledUp"), isSwitching = false)
        assertThat(seen.noteOnScreen(rowId("2"))).isTrue()
        assertThat(seen.noteOnScreen(rowId("2"))).isFalse()
        assertThat(seen.noteOnScreen(rowId("1"))).isFalse()
        assertThat(seen.noteOnScreen("a day")).isFalse()
    }

    @Test
    fun `the newest row the server has`() {
        val seen = SeenRows(ME)
        assertThat(seen.hasRows).isFalse()
        seen.noteBuild(listOf("1", "2", "3e").mapNotNull(::row), moments.getValue("scrolledUp"), isSwitching = false)
        assertThat(seen.hasRows).isTrue()
        assertThat(listOf("1", "2", "3").filter { seen.isNewestRow(rowId(it)) }).containsExactly("2")
        assertThat(listOf("$1", "$2", "$3").filter(seen::hasRow)).containsExactly("$1", "$2")
    }

    @Test
    fun `the SDK's marker with only my rows after it goes`() {
        val seen = SeenRows(ME)
        val rows = listOf("1", "2m", "3t").mapNotNull(::row)
        seen.noteBuild(rows, moments.getValue("scrolledUp"), isSwitching = false)
        val items = listOf(Item.Event(rows[0]), Item.Marker, Item.Event(rows[1]), Item.Event(rows[2]))
        assertThat(seen.placeMarker(items, rowLessSentAt = null)).isEqualTo(items - Item.Marker)
    }

    @Test
    fun `the server row a row on screen stands for`() {
        val seen = SeenRows(ME)
        seen.noteBuild(listOf("1", "2", "3e").mapNotNull(::row), moments.getValue("scrolledUp"), isSwitching = false)
        assertThat(seen.serverRowAtOrBefore(rowId("3"))?.eventId).isEqualTo("$2")
        assertThat(seen.serverRowAtOrBefore(rowId("1"))?.eventId).isEqualTo("$1")
        assertThat(seen.serverRowAtOrBefore("a day")).isNull()
    }

    private companion object {
        const val ME = "@me:h"
        val STEPS = setOf("load", "build", "onScreen", "endVisit")
        val STEP_DETAILS = setOf("moment", "switching", "arrivals")
        val RESULTS = setOf("name", "steps", "place", "expect", "rowLessSentAt", "newestSeen", "fullyRead", "among")

        val moments: Map<String, SeenMoment> = mapOf(
            "watching" to "ftf",
            "scrolledUp" to "fff",
            "watchingNew" to "ftt",
            "scrolledUpNew" to "fft",
            "awayAtEnd" to "tff",
            "backAtEnd" to "ttf",
            "watchingNewAtEnd" to "ttt",
        ).mapValues { (_, flags) -> SeenMoment(flags[0] == 't', flags[1] == 't', cameBackAt = 1000, flags[2] == 't') }
    }
}
