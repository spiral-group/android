/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** `ring-spend-vectors.json`, shared with iOS: a ring that ended while showing here never rings again from a redelivered push. */
class RingSpendVectorsTest {
    private val file = vectors("ring-spend-vectors.json")
    private val slotRows = SlotRows(callsOf(file))

    @Test
    fun `the vector file holds its 18 rows`() {
        assertWithMessage("rows").that(file.getValue("rows").rows.size).isEqualTo(18)
    }

    @Test
    fun `every ring spend row passes`() {
        val failures = file.getValue("rows").rows.mapNotNull(slotRows::failure)
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }

    @Test
    fun `R18 holds whatever ended the first account's ring`() {
        val r18 = file.getValue("rows").rows.single { it["name"].text!!.startsWith("R18 ") }
        val given = r18.getValue("given").jsonArray
        val failures = RingOver.entries.mapNotNull { why ->
            val end = "ringEnded r ${why.name.lowercase().replace(Regex("_([a-z])")) { it.groupValues[1].uppercase() }}"
            val row = JsonObject(r18 + ("given" to JsonArray(given.map { if (it.jsonPrimitive.content.startsWith("ringEnded ")) JsonPrimitive(end) else it })))
            slotRows.failure(row)?.let { "$why: $it" }
        }
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }
}
