/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test

class ReadProgressTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the receipts of W3`() {
        for (vector in objectVectors("read_progress", count = 11)) {
            val events = vector.texts("events").map(::event)
            val progress = ReadProgress(PEOPLE.getValue("me"))
            progress.update(events, dmUserId = vector.textOrNull("dm")?.let(PEOPLE::getValue))
            val state = progress.state.value
            if ("read" in vector) {
                expect.withMessage("$vector").that(events.map { it.id }.filter(state::isRead)).isEqualTo(vector.texts("read"))
            }
            if ("readersOfFailed" in vector) {
                expect.withMessage("$vector").that(state.readersOf("-failed")).isEmpty()
                expect.withMessage("$vector").that(vector.texts("readersOfFailed")).isEmpty()
            }
            for ((id, readers) in vector["readers"]?.jsonObject.orEmpty()) {
                val expected = readers.jsonArray.map { PEOPLE.getValue(it.jsonPrimitive.content) }
                expect.withMessage("$vector").that(state.readersOf(id).map { it.userId }).isEqualTo(expected)
            }
        }
    }

    private fun event(notation: String): ProgressEvent {
        val match = Regex("(!?)([ox])([^\\[ ]*)(?:\\[(.*)])?(?: with no row)?").matchEntire(notation)
        val (failed, sender, id, receipts) = checkNotNull(match) { notation }.destructured
        return ProgressEvent(
            id = id,
            isOwnMessage = sender == "o",
            isOnServer = failed.isEmpty(),
            receipts = receipts.split(',').filter { it.isNotEmpty() }.map { Reader(PEOPLE.getValue(it), timestamp = 0) },
        )
    }

    @Test
    fun `nothing was read before anything came`() {
        val state = ReadProgress(PEOPLE.getValue("me")).state.value
        assertThat(state.readersOf("1")).isEmpty()
        assertThat(state.isRead("1")).isFalse()
    }

    @Test
    fun `an update replaces what was there`() {
        val progress = ReadProgress(PEOPLE.getValue("me"))
        progress.update(listOf(event("o1[person]")), dmUserId = null)
        assertThat(progress.state.value.isRead("1")).isTrue()
        progress.update(listOf(event("o1"), event("o2")), dmUserId = null)
        assertThat(progress.state.value).isEqualTo(ReadProgressState(mapOf("1" to emptyList(), "2" to emptyList()), emptySet()))
    }

    private companion object {
        val PEOPLE = mapOf(
            "me" to "@me:spiral.test",
            "person" to "@alice:spiral.test",
            "agent" to "@assistant-alice:spiral.test",
            "stranger" to "@assistant-bob:elsewhere.test",
            "bob" to "@bob:spiral.test",
        )
    }
}
