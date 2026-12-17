/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** How long the slots keep a stopping call's ring event (S33, S39–S42 are what it is for). */
class CallSlotsTest {
    private fun ring(id: String) = CallRef(id, "@me", "!$id", "\$$id")

    private fun answered(vararg ids: String) = ids.flatMap { id ->
        listOf(SlotEvent.Ring(ring(id), 30_000), SlotEvent.Answer(id), SlotEvent.Register(ring(id), activeCanBeHeld = true))
    }

    @Test
    fun `a call an End takes out of its slot keeps its ring event until it has ended`() {
        // a is held, b active; c's answer ends a
        val (ending, effects) = runSlots(Slots(), answered("a", "b", "c"))
        assertThat(effects).contains(SlotEffect.End("a"))
        assertThat(ending.endingRingEventIds).containsExactly("a", "\$a")

        val (ended, _) = ending.reduce(SlotEvent.Ended("a"), atMs = 0) { null }
        assertThat(ended.endingRingEventIds).isEmpty()
    }

    @Test
    fun `the ring events of calls that never end are kept to the newest few`() {
        // Each answer gives the one before up while it has no session, so none of them ever sends its Ended
        val ids = (1..MAX_ENDING_RING_EVENT_IDS + 3).map { "r$it" }
        val (slots, _) = runSlots(Slots(), ids.flatMap { listOf(SlotEvent.Ring(ring(it), 30_000), SlotEvent.Answer(it)) })
        val givenUp = ids.dropLast(1)
        assertThat(slots.endingRingEventIds.keys).containsExactlyElementsIn(givenUp.takeLast(MAX_ENDING_RING_EVENT_IDS)).inOrder()
    }
}
