/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import android.view.MotionEvent
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.client.SpiralPostsSink
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.features.spiralpost.test.FakeSpiralPostInstance
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The phone's slots lent to timelines (W9 § 8.3, § 8.7): two timelines never share a slot of `:posts`, what `:posts` says of a slot
 * reaches only its borrower, and every way out gives the slot back.
 */
class SpiralPostSlotBrokerTest {
    private class FakeSpiralPostsSink : SpiralPostsSink {
        val opens = mutableListOf<Pair<Int, SpiralPostOpen>>()
        val mounts = mutableListOf<Pair<Int, Long>>()
        val closes = mutableListOf<Int>()

        override fun open(slot: Int, open: SpiralPostOpen) {
            opens += slot to open
        }

        override fun resize(slot: Int, width: Int, height: Int) = Unit

        override fun setVisible(slot: Int, visible: Boolean) = Unit

        override fun shown(slot: Int, top: Int, bottom: Int) = Unit

        override fun mount(slot: Int, generation: Long, prepared: SpiralPostsSink.Prepared) {
            mounts += slot to generation
        }

        override fun reply(slot: Int, generation: Long, requestId: String, payload: String) = Unit

        override fun push(slot: Int, generation: Long, message: String) = Unit

        override fun unmount(slot: Int, generation: Long) = Unit

        override fun reveal(slot: Int, generation: Long, reveal: Long, width: Int, height: Int) = Unit

        override fun touch(slot: Int, generation: Long, touch: SpiralPostTouch) {
            touches += Triple(slot, generation, touch.actionMasked)
        }

        val hovers = mutableListOf<Triple<Int, Long, Int>>()

        override fun hover(slot: Int, generation: Long, hover: SpiralPostHover) {
            hovers += Triple(slot, generation, hover.action)
        }

        override fun blur(slot: Int, generation: Long) {
            blurs += slot to generation
        }

        val keyboards = mutableListOf<Pair<Int, Long>>()

        override fun keyboard(slot: Int, generation: Long) {
            keyboards += slot to generation
        }

        val touches = mutableListOf<Triple<Int, Long, Int>>()
        val blurs = mutableListOf<Pair<Int, Long>>()

        override fun close(slot: Int) {
            closes += slot
        }
    }

    private val sink = FakeSpiralPostsSink()

    // Whether `:posts` is bound: its sink is there only then
    private var isConnected = true
    private val window = SpiralPostWindow(displayId = 0, width = 100, height = 100, isDark = false, ground = 0xFFF2F2F7.toInt(), hostToken = null)

    private fun TestScope.world(budget: Int): Pair<SpiralPostsRelay, SpiralPostSlotBroker> {
        val relay = SpiralPostsRelay(backgroundScope, { sink.takeIf { isConnected } }, { _, _, _ -> SpiralPostDocument("", "") }, EmptyCoroutineContext, { "" })
        relay.onReady(SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false))
        return relay to SpiralPostSlotBroker(relay, connect = {}, disconnect = {}, retry = {}, budget = budget, scope = backgroundScope)
    }

    /** The sequence of `:posts`' slot [global]'s newest open. */
    private fun lastOpen(global: Int) = sink.opens.last { it.first == global }.second.sequence

    @Test
    fun `a room and its thread never share a slot of posts' process`() = runTest {
        val (_, broker) = world(budget = 2)
        val room = broker.borrow()
        val thread = broker.borrow()
        assertThat(room.open(0, window)).isTrue()
        assertThat(thread.open(0, window)).isTrue()
        assertThat(sink.opens.map { it.first }).containsExactly(0, 1).inOrder()
        // `:posts` paints the row's ground under the page
        assertThat(sink.opens.map { it.second.ground }).containsExactly(window.ground, window.ground)
        // The budget is the phone's: a third slot isn't there for either
        assertThat(room.canOpen()).isFalse()
        assertThat(room.open(1, window)).isFalse()
        // The same slot moved to another row stays where it was
        assertThat(room.open(0, window)).isTrue()
        assertThat(sink.opens.map { it.first }).containsExactly(0, 1, 0).inOrder()
    }

    @Test
    fun `a surface and a gone reach only the slot's borrower`() = runTest {
        val (relay, broker) = world(budget = 2)
        val room = broker.borrow()
        val thread = broker.borrow()
        val roomGone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        val threadGone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        backgroundScope.launch { room.gone.collect { roomGone += it } }
        backgroundScope.launch { thread.gone.collect { threadGone += it } }
        room.open(0, window)
        thread.open(0, window)
        runCurrent()
        relay.onSurface(1, lastOpen(1), "thread's window")
        runCurrent()
        assertThat(thread.surface(0).value).isEqualTo("thread's window")
        assertThat(room.surface(0).value).isNull()
        backgroundScope.launch { thread.mount(0, binding()) }
        runCurrent()
        relay.onGone(1, sink.mounts.last().second, SpiralGoneReason.Crashed.code)
        runCurrent()
        assertThat(threadGone).containsExactly(0 to SpiralGoneReason.Crashed)
        assertThat(roomGone).isEmpty()
    }

    @Test
    fun `when posts' process dies every lease is given back`() = runTest {
        val (relay, broker) = world(budget = 2)
        val room = broker.borrow()
        val gone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        backgroundScope.launch { room.gone.collect { gone += it } }
        room.open(0, window)
        room.open(1, window)
        runCurrent()
        relay.onProcessDied()
        runCurrent()
        assertThat(gone).containsExactly(0 to SpiralGoneReason.ProcessDied, 1 to SpiralGoneReason.ProcessDied)
        val thread = broker.borrow()
        assertThat(thread.open(0, window)).isTrue()
        assertThat(thread.open(1, window)).isTrue()
    }

    @Test
    fun `a timeline that disconnects gives back every slot it held`() = runTest {
        val (_, broker) = world(budget = 2)
        val room = broker.borrow()
        room.open(0, window)
        room.open(1, window)
        room.disconnect()
        assertThat(sink.closes).containsExactly(0, 1)
        val thread = broker.borrow()
        assertThat(thread.open(0, window)).isTrue()
        assertThat(thread.open(1, window)).isTrue()
    }

    @Test
    fun `a slot lent again never shows the last borrower's surface`() = runTest {
        val (relay, broker) = world(budget = 1)
        val room = broker.borrow()
        val thread = broker.borrow()
        room.open(0, window)
        val roomsOpen = lastOpen(0)
        relay.onSurface(0, roomsOpen, "room's window")
        runCurrent()
        assertThat(room.surface(0).value).isEqualTo("room's window")
        room.close(0)
        thread.open(0, window)
        runCurrent()
        assertThat(thread.surface(0).value).isNull()
        // The room's window, late from posts' process: it answers an open that is closed
        relay.onSurface(0, roomsOpen, "room's window, late")
        runCurrent()
        assertThat(thread.surface(0).value).isNull()
        relay.onSurface(0, lastOpen(0), "thread's window")
        runCurrent()
        assertThat(thread.surface(0).value).isEqualTo("thread's window")
    }

    @Test
    fun `a gone queued for a slot's last borrower is not charged to the next`() = runTest {
        val (relay, broker) = world(budget = 1)
        val room = broker.borrow()
        val thread = broker.borrow()
        val threadGone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        backgroundScope.launch { thread.gone.collect { threadGone += it } }
        room.open(0, window)
        backgroundScope.launch { room.mount(0, binding()) }
        runCurrent()
        // The room's app dies; before the main thread passes it on, the room closes the slot and the thread borrows it
        relay.onGone(0, sink.mounts.last().second, SpiralGoneReason.Crashed.code)
        room.close(0)
        assertThat(thread.open(0, window)).isTrue()
        runCurrent()
        assertThat(threadGone).isEmpty()
        // The thread's own app dying still reaches it
        backgroundScope.launch { thread.mount(0, binding()) }
        runCurrent()
        relay.onGone(0, sink.mounts.last().second, SpiralGoneReason.Killed.code)
        runCurrent()
        assertThat(threadGone).containsExactly(0 to SpiralGoneReason.Killed)
    }

    @Test
    fun `a slot lent again while posts' process is dead hears that its open went nowhere`() = runTest {
        val (relay, broker) = world(budget = 1)
        val room = broker.borrow()
        val thread = broker.borrow()
        val threadGone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        backgroundScope.launch { thread.gone.collect { threadGone += it } }
        room.open(0, window)
        runCurrent()
        // `:posts` dies; before the main thread passes its death on, the room closes the slot and the thread borrows it
        isConnected = false
        relay.onProcessDied()
        room.close(0)
        assertThat(thread.open(0, window)).isTrue()
        runCurrent()
        // The room's death is older than the thread's open, but the thread's open reached no `:posts`: it waits for no surface
        assertThat(threadGone).containsExactly(0 to SpiralGoneReason.ProcessDied)
        assertThat(broker.borrow().canOpen()).isTrue()
    }

    @Test
    fun `a host token of the wrong type opens nothing`() = runTest {
        val (_, broker) = world(budget = 1)
        val room = broker.borrow()
        assertThat(room.open(0, window.copy(hostToken = "not a binder"))).isFalse()
        assertThat(sink.opens).isEmpty()
        assertThat(room.canOpen()).isTrue()
    }

    @Test
    fun `touches, blurs and the posts' own input cross between a timeline's slots and posts' slots, never to another timeline`() = runTest {
        val (relay, broker) = world(budget = 2)
        val room = broker.borrow()
        val thread = broker.borrow()
        val roomInputs = mutableListOf<SpiralPostsRelay.Input>()
        val threadInputs = mutableListOf<SpiralPostsRelay.Input>()
        backgroundScope.launch { room.inputs.collect { roomInputs += it } }
        backgroundScope.launch { thread.inputs.collect { threadInputs += it } }
        // The room's slot 1 is posts' 0, the thread's slot 0 is posts' 1: neither side's number is the other's
        room.open(1, window)
        thread.open(0, window)
        backgroundScope.launch { room.mount(1, binding()) }
        backgroundScope.launch { thread.mount(0, binding()) }
        runCurrent()
        val roomGeneration = sink.mounts.last { it.first == 0 }.second
        val threadGeneration = sink.mounts.last { it.first == 1 }.second
        relay.onMounted(0, roomGeneration, SpiralMountOutcome.Painted.code)
        relay.onMounted(1, threadGeneration, SpiralMountOutcome.Painted.code)
        runCurrent()

        assertThat(thread.touch(0, aFinger(MotionEvent.ACTION_DOWN))).isTrue()
        assertThat(room.touch(1, aFinger(MotionEvent.ACTION_UP))).isTrue()
        assertThat(sink.touches).containsExactly(
            Triple(1, threadGeneration, MotionEvent.ACTION_DOWN),
            Triple(0, roomGeneration, MotionEvent.ACTION_UP),
        ).inOrder()
        // A slot the timeline doesn't hold goes nowhere
        assertThat(thread.touch(1, aFinger(MotionEvent.ACTION_DOWN))).isFalse()
        thread.blur(0)
        room.blur(0)
        assertThat(sink.blurs).containsExactly(1 to threadGeneration)

        relay.onClaim(1, threadGeneration, 42)
        relay.onEditing(0, roomGeneration, true)
        relay.onField(1, threadGeneration, 1, 2, 3, 4)
        runCurrent()
        assertThat(threadInputs).containsExactly(
            SpiralPostsRelay.Input.Claim(slot = 0, downTime = 42),
            SpiralPostsRelay.Input.Field(slot = 0, field = SpiralPostField(1, 2, 3, 4)),
        ).inOrder()
        assertThat(roomInputs).containsExactly(SpiralPostsRelay.Input.Keyboard(slot = 1, isEditing = true))
        thread.keyboard(0)
        room.keyboard(0)
        assertThat(sink.keyboards).containsExactly(1 to threadGeneration)
    }

    private fun aFinger(action: Int) = SpiralPostTouch(
        downTime = 1_000,
        eventTime = 1_000,
        action = action,
        pointerIds = intArrayOf(0),
        toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER),
        x = floatArrayOf(10f),
        y = floatArrayOf(20f),
        pressure = floatArrayOf(1f),
        size = floatArrayOf(0f),
    )

    private fun binding(): SpiralPostsRelay.Binding {
        val manifest = aSpiralAppManifest(runtime = "1.3", entry = "app.js")
        val artifact = SpiralAppArtifact("ab".repeat(32), manifest, "export default 1".encodeToByteArray(), isCompiled = true)
        return SpiralPostsRelay.Binding(FakeSpiralAppPostSession(EventId("\$post")), FakeSpiralPostInstance(), artifact, "1.3", "post", "@me:x", "en", 1f)
    }
}
