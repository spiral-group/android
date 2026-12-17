/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import android.view.MotionEvent
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

private fun aHover(action: Int = MotionEvent.ACTION_HOVER_MOVE) = SpiralPostHover(eventTime = 1_000, action = action, x = 10f, y = 20f)

/**
 * A screen reader in a live post (TalkBack inside a live post): its exploring finger reaches the post as a touch would, and is never one;
 * an action on one of the post's nodes (`activated`, `:posts`' word: TalkBack's double-tap, Switch Access's select, Voice Access's «tap»,
 * a hardware key's Enter) counts as the reader's touch only while an accessibility service is on or the post's window has the input, the
 * post shows ready, and within a budget (operator, 2026-12-09: any action through an accessibility service is touching the post).
 */
class SpiralPostReaderTest {
    private fun TestScope.ready(world: SpiralPostWorld, name: String = "a"): FakeSpiralPostRow {
        val row = world.show(name)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state(name).phase).isEqualTo(Phase.Ready)
        return row
    }

    private fun TestScope.activate(world: SpiralPostWorld, slot: Int = 0, isField: Boolean = false) {
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Activated(slot, isField))
        runCurrent()
    }

    /** The page took the reader's action into a field and waits for the keyboard. */
    private fun TestScope.askField(world: SpiralPostWorld) {
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
    }

    @Test
    fun `a hover reaches a post shown ready in its row, and is never the reader's touch`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(world.registry.hover(world.id("a"), row, aHover(MotionEvent.ACTION_HOVER_ENTER))).isTrue()
        assertThat(world.registry.hover(world.id("a"), row, aHover())).isTrue()
        assertThat(world.slots.hovers).containsExactly(0 to MotionEvent.ACTION_HOVER_ENTER, 0 to MotionEvent.ACTION_HOVER_MOVE).inOrder()
        // Nothing recorded as a touch: a shared write after it isn't «touched», and no keyboard opens for the page's field
        assertThat(world.touchesMade.last().calls).isEmpty()
        askField(world)
        assertThat(row.placedFor).isEmpty()
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        world.close()
    }

    @Test
    fun `no hover reaches a card, a post starting, another row or a covered timeline`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a")
        assertThat(world.registry.hover(world.id("a"), row, aHover())).isFalse()
        world.slots.hold = CompletableDeferred()
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.registry.hover(world.id("a"), row, aHover())).isFalse()
        world.slots.hold!!.complete(Unit)
        runCurrent()
        assertThat(world.registry.hover(world.id("a"), FakeSpiralPostRow("other", world.slots.calls), aHover())).isFalse()
        world.registry.setCovered(true)
        assertThat(world.registry.hover(world.id("a"), row, aHover())).isFalse()
        assertThat(world.slots.hovers).isEmpty()
        world.close()
    }

    @Test
    fun `a screen reader's activation counts as the reader's touch, and lets the keyboard open for the page's field`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        activate(world)
        val now = testScheduler.currentTime / 1000.0
        assertThat(world.touchesMade.last().calls).containsExactly("record" to now)
        // The page took it into a field: the row is placed for it, and the keyboard may open
        askField(world)
        assertThat(row.placedFor).hasSize(1)
        row.place()
        runCurrent()
        assertThat(world.slots.calls).contains("keyboard 0")
        world.close()
    }

    @Test
    fun `a double-tap on the page's field gives the post's window the input, then its keyboard opens where the row placed it`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        // On a button: the reader's touch, but the input stays where it is
        activate(world)
        assertThat(row.inputsTaken).isEqualTo(0)
        // On a field: the post's window takes the input before `:posts` tells the field, as after a tap's end
        activate(world, isField = true)
        assertThat(row.inputsTaken).isEqualTo(1)
        askField(world)
        assertThat(row.placedFor).containsExactly(SpiralPostField(0, 100, 200, 150))
        row.place()
        runCurrent()
        assertThat(world.slots.calls).containsAtLeast("take input a", "keyboard 0").inOrder()
        world.close()
    }

    @Test
    fun `a screen reader's swipe to a part of the post the list hides brings it into sight, while TalkBack explores and inside the row`() =
        runTest {
            val world = SpiralPostWorld(this)
            val row = ready(world)
            world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Sight(0, SpiralPostField(10, -50, 200, 40)))
            runCurrent()
            // Only its part inside the row
            assertThat(row.broughtIntoSight).containsExactly(SpiralPostField(10, 0, 200, 40))
            // Nothing inside the row, or no TalkBack exploring: nothing moves
            world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Sight(0, SpiralPostField(10, -50, 200, -10)))
            world.isReaderExploring = false
            world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Sight(0, SpiralPostField(10, 100, 200, 140)))
            runCurrent()
            assertThat(row.broughtIntoSight).hasSize(1)
            world.close()
        }

    private fun TestScope.sight(world: SpiralPostWorld) {
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Sight(0, SpiralPostField(10, 100, 200, 140)))
        runCurrent()
    }

    @Test
    fun `a place brought into sight has a budget apart from the reader's activations, and none comes for a post not shown ready`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        // Double-taps that spend the second's activations leave the sights whole
        repeat(SpiralPostRegistry.MAX_ACTIVATIONS_PER_SECOND) { activate(world) }
        sight(world)
        assertThat(row.broughtIntoSight).hasSize(1)
        // And a sight takes nothing from the activations (plan «Hardening (hardening 12's lane…)», (6)): every double-tap of the next
        // second counts after one
        advanceTimeBy(1_000)
        sight(world)
        repeat(SpiralPostRegistry.MAX_ACTIVATIONS_PER_SECOND) { activate(world) }
        assertThat(row.broughtIntoSight).hasSize(2)
        assertThat(world.touchesMade.last().calls).hasSize(2 * SpiralPostRegistry.MAX_ACTIVATIONS_PER_SECOND)
        // Its row scrolled out of sight: still running, no longer shown ready
        advanceTimeBy(1_000)
        world.registry.moved(world.id("a"), row, 0.0, top = 100)
        runCurrent()
        assertThat(world.state("a").phase).isNotEqualTo(Phase.Ready)
        sight(world)
        assertThat(row.broughtIntoSight).hasSize(2)
        world.close()
    }

    @Test
    fun `a row brings a place into sight at most once a second, and never while the list moves`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        sight(world)
        sight(world)
        advanceTimeBy(500)
        sight(world)
        assertThat(row.broughtIntoSight).hasSize(1)
        advanceTimeBy(500)
        // The reader drags the list: its row moves every frame
        world.registry.moved(world.id("a"), row, 1.0, top = 80)
        advanceTimeBy(16)
        world.registry.moved(world.id("a"), row, 1.0, top = 60)
        sight(world)
        assertThat(row.broughtIntoSight).hasSize(1)
        // Still again
        advanceTimeBy(200)
        sight(world)
        assertThat(row.broughtIntoSight).hasSize(2)
        world.close()
    }

    @Test
    fun `a double-tap on a field that doesn't count gives the post nothing`() = runTest {
        val world = SpiralPostWorld(this)
        world.isReaderExploring = false
        world.isAssistiveOn = false
        val row = ready(world)
        activate(world, isField = true)
        assertThat(row.inputsTaken).isEqualTo(0)
        askField(world)
        assertThat(row.placedFor).isEmpty()
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        world.close()
    }

    @Test
    fun `an activation counts for nothing with no accessibility service on and no input, or for a post not shown ready`() = runTest {
        val world = SpiralPostWorld(this)
        world.isReaderExploring = false
        world.isAssistiveOn = false
        val row = ready(world)
        activate(world)
        assertThat(world.touchesMade.last().calls).isEmpty()
        askField(world)
        assertThat(row.placedFor).isEmpty()
        // A service on, but the timeline is covered by another screen
        world.isAssistiveOn = true
        world.registry.setCovered(true)
        activate(world)
        assertThat(world.touchesMade.last().calls).isEmpty()
        world.registry.setCovered(false)
        runCurrent()
        // A slot no post of this timeline runs in
        activate(world, slot = 3)
        assertThat(world.touchesMade.last().calls).isEmpty()
        world.close()
    }

    @Test
    fun `activations past a person's double-taps are dropped`() = runTest {
        val world = SpiralPostWorld(this)
        ready(world)
        repeat(SpiralPostRegistry.MAX_ACTIVATIONS_PER_SECOND + 3) { activate(world) }
        assertThat(world.touchesMade.last().calls).hasSize(SpiralPostRegistry.MAX_ACTIVATIONS_PER_SECOND)
        advanceTimeBy(1_000)
        activate(world)
        assertThat(world.touchesMade.last().calls).hasSize(SpiralPostRegistry.MAX_ACTIVATIONS_PER_SECOND + 1)
        world.close()
    }

    @Test
    fun `an action through any accessibility service counts as the reader's touch, not only TalkBack exploring by touch`() = runTest {
        // Switch Access's select, Voice Access's «tap»: a service is on, nothing explores by touch
        val world = SpiralPostWorld(this)
        world.isReaderExploring = false
        world.isAssistiveOn = true
        val row = ready(world)
        advanceTimeBy(500)
        activate(world)
        assertThat(world.touchesMade.last().calls).containsExactly("record" to (SETTLED + 500) / 1000.0)
        // One on a field gives the post's window the input, as TalkBack's double-tap does, so its keyboard may open
        activate(world, isField = true)
        assertThat(row.inputsTaken).isEqualTo(1)
        world.close()
    }

    @Test
    fun `a hardware key's activation counts while the post's window has the input, with no accessibility service on`() = runTest {
        val world = SpiralPostWorld(this)
        world.isReaderExploring = false
        world.isAssistiveOn = false
        val row = ready(world)
        // The post's window hasn't the input (a key is the app's): nothing
        activate(world)
        assertThat(world.touchesMade.last().calls).isEmpty()
        // After a tap the post holds the input: Enter on its focused button, seconds later, is a touch of its own
        row.hasInput = true
        activate(world)
        assertThat(world.touchesMade.last().calls.map { it.first }).containsExactly("record")
        world.close()
    }

    @Test
    fun `a reader's hover over a post counts for nothing, and only the activation after it is a touch`() = runTest {
        // TalkBack exploring by touch moves its focus through a post with hovers; only its double-tap's activation, told by `:posts`, counts
        val world = SpiralPostWorld(this)
        world.isReaderExploring = true
        world.isAssistiveOn = true
        val row = ready(world)
        world.registry.hover(world.id("a"), row, aHover(MotionEvent.ACTION_HOVER_ENTER))
        world.registry.hover(world.id("a"), row, aHover(MotionEvent.ACTION_HOVER_MOVE))
        world.registry.hover(world.id("a"), row, aHover(MotionEvent.ACTION_HOVER_EXIT))
        assertThat(world.touchesMade.last().calls).isEmpty()
        activate(world)
        assertThat(world.touchesMade.last().calls.map { it.first }).containsExactly("record")
        world.close()
    }

    private companion object {
        const val SETTLED = SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10
    }
}
