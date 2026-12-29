/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** What a new call would end, as the question before it reads it ([CallRegistry.endedByStart]). */
class EndedByStartTest {
    @Test
    fun `with no call on a start ends nothing`() = runTest {
        val r = Registry(this)
        assertThat(r.registry.endedByStart(ME, ROOM)).isEmpty()
        // A ring that only rings isn't a call the person is in
        r.registry.ring(aRing(room = OTHER_ROOM))
        runCurrent()
        assertThat(r.ringingId).isNotNull()
        assertThat(r.registry.endedByStart(ME, ROOM)).isEmpty()
    }

    @Test
    fun `a call is ended by a start in another chat from the moment its own start opens it, till it is over`() = runTest {
        val r = Registry(this)
        val opens = CompletableDeferred<Boolean>()
        r.sessions.opens = { opens.await() }
        val id = anId()
        launch { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        assertThat(r.registry.endedByStart(ME, OTHER_ROOM)).containsExactly(id)
        assertWithMessage("its own chat").that(r.registry.endedByStart(ME, ROOM)).isEmpty()
        opens.complete(true)
        runCurrent()
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
        assertThat(r.registry.endedByStart(ME, OTHER_ROOM)).containsExactly(id)
        assertThat(r.registry.endedByStart(ME, ROOM)).isEmpty()
        assertWithMessage("the same chat under the other account").that(r.registry.endedByStart(OTHER_ME, ROOM)).containsExactly(id)

        r.registry.hangUp(id)
        runCurrent()
        // Its screen still says how it ended
        assertThat(r.registry.calls.value).containsKey(id)
        assertThat(r.registry.endedByStart(ME, OTHER_ROOM)).isEmpty()
    }

    @Test
    fun `a start that came to nothing, or that its screen left, isn't a call to end`() = runTest {
        val r = Registry(this)
        r.sessions.opens = { false }
        r.registry.start(anId(), ME, ROOM, CallMedia.AUDIO)
        assertThat(r.registry.endedByStart(ME, OTHER_ROOM)).isEmpty()

        r.sessions.opens = { CompletableDeferred<Boolean>().await() }
        val id = anId()
        val start = launch { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        r.registry.abandonStart(id)
        runCurrent()
        assertThat(r.registry.endedByStart(ME, OTHER_ROOM)).isEmpty()
        start.cancel()
    }

    @Test
    fun `an answered ring counts before its call is there, and a start ends the held call too, but in neither's own chat`() = runTest {
        val r = Registry(this)
        val opens = CompletableDeferred<Boolean>()
        r.sessions.opens = { opens.await() }
        val first = answer(r, "\$first", ROOM)
        assertThat(r.registry.slots.value.accepted?.id).isEqualTo(first)
        assertThat(r.registry.endedByStart(ME, THIRD_ROOM)).containsExactly(first)
        opens.complete(true)
        runCurrent()
        val second = answer(r, "\$second", OTHER_ROOM)
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(first)
        assertThat(r.registry.endedByStart(ME, THIRD_ROOM)).containsExactly(first, second)
        assertWithMessage("a return").that(r.registry.endedByStart(ME, OTHER_ROOM)).isEmpty()
        assertWithMessage("a swap").that(r.registry.endedByStart(ME, ROOM)).isEmpty()

        // What it says is what a start does
        val third = anId()
        r.registry.start(third, ME, THIRD_ROOM, CallMedia.AUDIO)
        advanceTimeBy(3_000)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(third)
        assertThat(r.registry.slots.value.held).isNull()
        assertThat(r.registry.endedByStart(ME, ROOM)).containsExactly(third)
    }

    /** What a tap on a call that goes on asks first (the Calls tab): a return to it, or its chat. */
    @Test
    fun `an account is in its own calls here, on or held, not in the other account's in the same chat, and in none that is over`() = runTest {
        val r = Registry(this)
        val here = DefaultCallsHere(r.registry)
        val first = answer(r, "\$first", ROOM)
        advanceTimeBy(1_000)
        val second = answer(r, "\$second", OTHER_ROOM)
        advanceTimeBy(1_000)
        assertThat(r.registry.slots.value.held?.id).isEqualTo(first)
        assertThat(here.isIn(ME, ROOM)).isTrue()
        assertThat(here.isIn(ME, OTHER_ROOM)).isTrue()
        assertThat(here.isIn(OTHER_ME, ROOM)).isFalse()
        assertThat(here.isIn(ME, THIRD_ROOM)).isFalse()
        r.registry.hangUp(second)
        runCurrent()
        assertThat(here.isIn(ME, OTHER_ROOM)).isFalse()
    }

    @Test
    fun `under a phone call a start is refused, so it ends nothing`() = runTest {
        val r = Registry(this)
        val id = anId()
        r.registry.start(id, ME, ROOM, CallMedia.AUDIO)
        r.audio.isPhoneCallActive.value = true
        assertThat(r.registry.endedByStart(ME, OTHER_ROOM)).isEmpty()
        assertThat(r.registry.start(anId(), ME, OTHER_ROOM, CallMedia.AUDIO)).isEqualTo(CallStart.PhoneCallActive)
        assertThat(r.registry.slots.value.active?.id).isEqualTo(id)
    }

    @Test
    fun `whoever follows it hears of an answer, a swap and an end, and not of a call that only goes from opening to on`() = runTest {
        val r = Registry(this)
        val heard = mutableListOf<List<String>>()
        backgroundScope.launch { r.registry.followEndedByStart(ME, THIRD_ROOM).collect { heard += it } }
        runCurrent()
        val opens = CompletableDeferred<Boolean>()
        r.sessions.opens = { opens.await() }
        val first = answer(r, "\$first", ROOM)
        opens.complete(true)
        advanceTimeBy(1_000)
        assertThat(heard).containsExactly(emptyList<String>(), listOf(first)).inOrder()
        val second = answer(r, "\$second", OTHER_ROOM)
        advanceTimeBy(1_000)
        assertThat(heard.last()).containsExactly(second, first).inOrder()
        r.registry.swap()
        advanceTimeBy(1_000)
        assertThat(heard.last()).containsExactly(first, second).inOrder()
        r.registry.hangUp(first)
        advanceTimeBy(1_000)
        assertThat(heard.last()).containsExactly(second)
        r.registry.hangUp(second)
        runCurrent()
        assertThat(heard.last()).isEmpty()
        // Each once, but for no call before and after
        assertThat(heard.drop(1)).containsNoDuplicates()
    }

    @Test
    fun `whoever follows it hears of a start that opens, and that it came to nothing`() = runTest {
        val r = Registry(this)
        val heard = mutableListOf<List<String>>()
        backgroundScope.launch { r.registry.followEndedByStart(ME, OTHER_ROOM).collect { heard += it } }
        runCurrent()
        val opens = CompletableDeferred<Boolean>()
        r.sessions.opens = { opens.await() }
        val id = anId()
        launch { r.registry.start(id, ME, ROOM, CallMedia.AUDIO) }
        runCurrent()
        assertThat(heard).containsExactly(emptyList<String>(), listOf(id)).inOrder()
        opens.complete(false)
        runCurrent()
        assertThat(heard.last()).isEmpty()
    }

    /** Answered, though its call may still be opening. */
    private fun TestScope.answer(r: Registry, eventId: String, room: RoomId): String {
        r.registry.ring(aRing(eventId = eventId, room = room))
        runCurrent()
        val id = r.ringingId!!
        async { r.registry.answer(id) }
        runCurrent()
        return id
    }
}
