/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import android.view.MotionEvent
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** One finger at (10, 20). */
private fun aTouch(action: Int = MotionEvent.ACTION_DOWN, downTime: Long = 1_000) = SpiralPostTouch(
    downTime = downTime,
    eventTime = downTime,
    action = action,
    pointerIds = intArrayOf(0),
    toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER),
    x = floatArrayOf(10f),
    y = floatArrayOf(20f),
    pressure = floatArrayOf(1f),
    size = floatArrayOf(0f),
)

/** The registry decides which touches reach a post (AD68 (1)): only one whose app shows where the touch is, ready, in sight. */
class SpiralPostTouchTest {
    private fun TestScope.ready(world: SpiralPostWorld, name: String = "a"): FakeSpiralPostRow {
        val row = world.show(name)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state(name).phase).isEqualTo(Phase.Ready)
        return row
    }

    private fun SpiralPostWorld.touch(name: String, row: SpiralPostRow, action: Int = MotionEvent.ACTION_DOWN) =
        registry.touch(id(name), row, aTouch(action))

    /** A tap on [row] that reached its post's field: the row placed for it, and the keyboard let open (Back the page's). */
    private fun TestScope.typeIn(world: SpiralPostWorld, row: FakeSpiralPostRow, name: String = "a") {
        advanceTimeBy(10)
        assertThat(world.touch(name, row)).isTrue()
        assertThat(world.touch(name, row, MotionEvent.ACTION_UP)).isTrue()
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        row.place()
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Keyboard(0, true))
        runCurrent()
    }

    @Test
    fun `a touch reaches a post that shows in its row, ready, and counts as the reader's until the list takes it`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(world.touch("a", row)).isTrue()
        assertThat(world.touch("a", row, MotionEvent.ACTION_MOVE)).isTrue()
        assertThat(world.slots.touches).containsExactly(0 to MotionEvent.ACTION_DOWN, 0 to MotionEvent.ACTION_MOVE).inOrder()
        val touches = world.touchesMade.last()
        val now = testScheduler.currentTime / 1000.0
        // Each of the gesture's events is the reader's touch, told to the crate's touches in seconds
        assertThat(touches.calls).containsExactly("record" to now, "record" to now).inOrder()
        // The list took the gesture: the post hears the cancel, and the touch is taken back from the crate's touches
        assertThat(world.touch("a", row, MotionEvent.ACTION_CANCEL)).isTrue()
        assertThat(touches.calls.last()).isEqualTo("revoke" to null)
        world.close()
    }

    @Test
    fun `no touch reaches a card, a post starting, or another row`() = runTest {
        val world = SpiralPostWorld(this)
        // Its card: nothing mounted yet
        val row = world.show("a")
        assertThat(world.touch("a", row)).isFalse()
        // Starting: mounted, not drawn
        world.slots.hold = CompletableDeferred()
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounted).containsKey(0)
        assertThat(world.state("a").phase).isNotEqualTo(Phase.Ready)
        assertThat(world.touch("a", row)).isFalse()
        world.slots.hold!!.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        // A row that doesn't show it, and a post nobody knows
        assertThat(world.touch("a", FakeSpiralPostRow("other", world.slots.calls))).isFalse()
        assertThat(world.touch("b", row)).isFalse()
        assertThat(world.slots.touches).isEmpty()
        world.close()
    }

    @Test
    fun `no touch reaches a post that failed to start`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.outcomes += SpiralMountOutcome.Failed
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isNotNull()
        assertThat(world.touch("a", row)).isFalse()
        assertThat(world.slots.touches).isEmpty()
        world.close()
    }

    @Test
    fun `no touch reaches a post away, covered, or stopped`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        // Its row left the list: the app is kept, away
        world.registry.detach(world.id("a"), row)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        assertThat(world.touch("a", row)).isFalse()
        // Back in a row, its surface there, but not drawn there yet: still away, its picture or card shows
        val hold = CompletableDeferred<Unit>()
        world.slots.revealHold = hold
        val back = world.show("a", rowName = "a2")
        runCurrent()
        assertThat(back.shown).isNotNull()
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        assertThat(world.touch("a", back)).isFalse()
        hold.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.touch("a", back)).isTrue()
        // Then the timeline covered by another screen
        world.registry.setCovered(true)
        assertThat(world.touch("a", back)).isFalse()
        world.registry.setCovered(false)
        runCurrent()
        // Its app died: stopped, nothing reaches it
        world.slots.die(0, SpiralGoneReason.Hung)
        runCurrent()
        assertThat(world.touch("a", back)).isFalse()
        assertThat(world.slots.touches).containsExactly(0 to MotionEvent.ACTION_DOWN)
        world.close()
        assertThat(world.touch("a", back)).isFalse()
    }

    @Test
    fun `open full screen, the viewer takes the touches and the row none`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(world.registry.expand(world.id("a"))).isTrue()
        val viewer = FakeSpiralPostRow("viewer", world.slots.calls, width = 1_080, height = 2_000)
        world.registry.viewerMoved(world.id("a"), viewer)
        runCurrent()
        assertThat(world.state("a").isExpanded).isTrue()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.touch("a", row)).isFalse()
        assertThat(world.touch("a", viewer)).isTrue()
        world.registry.collapse()
        runCurrent()
        assertThat(world.touch("a", viewer)).isFalse()
        assertThat(world.touch("a", row)).isTrue()
        world.close()
    }

    @Test
    fun `a page's claim reaches the row that shows it, and only a running one`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Claim(0, 1_000))
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Claim(1, 2_000))
        runCurrent()
        assertThat(row.claims).containsExactly(1_000L)
        world.slots.die(0, SpiralGoneReason.Hung)
        runCurrent()
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Claim(0, 3_000))
        runCurrent()
        assertThat(row.claims).containsExactly(1_000L)
        world.close()
    }

    @Test
    fun `while a page holds the keyboard Back drops it there, and a post that stops lets it go`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        typeIn(world, row)
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        world.registry.dropKeyboard()
        assertThat(world.slots.calls.last()).isEqualTo("blur 0")
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        // The page says so itself
        typeIn(world, row)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, false))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        // Its app went with the keyboard up: Back is the screen's again
        typeIn(world, row)
        world.slots.die(0, SpiralGoneReason.Hung)
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        // A slot with nothing running says nothing
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(3, true))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.close()
    }

    @Test
    fun `a page's own word never takes Back, not even just after a tap, only the keyboard main let open does`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        // Unasked: a page can't take Back for itself
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, true))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        // Just after a tap, without a field placed and let open
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, true))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        typeIn(world, row)
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        world.registry.dropKeyboard()
        // Long after the tap, the page's word comes too late
        advanceTimeBy(2_000)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, true))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.close()
    }

    @Test
    fun `the keyboard showing over a post that has the input takes Back, though its page said it held no field`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        // A tap into a field the input method didn't serve yet: the page says it holds none, and WebView opens the keyboard itself
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, false))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.registry.keyboardOver(world.id("a"), row, shown = true)
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        // Back closes it, and leaves nothing else
        world.registry.dropKeyboard()
        assertThat(world.slots.calls.last()).isEqualTo("blur 0")
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        // Closed by itself (the keyboard's own key): Back is the screen's again
        world.registry.keyboardOver(world.id("a"), row, shown = true)
        world.registry.keyboardOver(world.id("a"), row, shown = false)
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        // Over a row that doesn't show the post, or a post covered: nothing
        world.registry.keyboardOver(world.id("a"), FakeSpiralPostRow("other", world.slots.calls), shown = true)
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.registry.setCovered(true)
        world.registry.keyboardOver(world.id("a"), row, shown = true)
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.close()
    }

    @Test
    fun `a field a page took just after a tap places its row, inside the row only, then lets the keyboard open`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(world.touch("a", row)).isTrue()
        assertThat(world.touch("a", row, MotionEvent.ACTION_UP)).isTrue()
        // The page's word, past the row's edges (the row is 1000 × 600): only the part inside counts
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(-50, 500, 2_000, 9_000)))
        runCurrent()
        assertThat(row.placedFor).containsExactly(SpiralPostField(0, 500, 1_000, 600))
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        row.place()
        assertThat(world.slots.calls.last()).isEqualTo("keyboard 0")
        // Once per tap: a second field for the same tap moves nothing
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 0, 10, 10)))
        runCurrent()
        assertThat(row.placedFor).hasSize(1)
        // A later tap's field nowhere inside the row places nothing, and the keyboard may open where it is
        world.slots.calls.clear()
        advanceTimeBy(100)
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, -90, 10, -10)))
        runCurrent()
        assertThat(row.placedFor).hasSize(1)
        assertThat(world.slots.calls).containsExactly("keyboard 0")
        world.close()
    }

    @Test
    fun `a field comes to nothing unasked, long after a tap, from a post not shown, or once its post stopped showing`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        val field = SpiralPostField(0, 100, 200, 150)
        // Unasked: no tap reached it
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, field))
        runCurrent()
        // Long after the tap
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        advanceTimeBy(2_000)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, field))
        runCurrent()
        assertThat(row.placedFor).isEmpty()
        // Just tapped, but covered by another screen before the word came
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        world.registry.setCovered(true)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, field))
        runCurrent()
        assertThat(row.placedFor).isEmpty()
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        world.close()

        // Placed, but its row left the list before it stood still: the keyboard stays shut
        val left = SpiralPostWorld(this)
        val leftRow = ready(left)
        left.touch("a", leftRow)
        left.touch("a", leftRow, MotionEvent.ACTION_UP)
        left.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, field))
        runCurrent()
        assertThat(leftRow.placedFor).containsExactly(field)
        left.registry.detach(left.id("a"), leftRow)
        runCurrent()
        leftRow.place()
        assertThat(left.slots.calls).doesNotContain("keyboard 0")
        left.close()
    }

    @Test
    fun `the keyboard let open after the row was placed holds Back, however long the placing took`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        advanceTimeBy(650)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        // A slow phone: the row stands still only past the tap's second
        advanceTimeBy(500)
        row.place()
        assertThat(world.slots.calls.last()).isEqualTo("keyboard 0")
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        assertThat(row.isKeptInSight).isTrue()
        // The page's own word, later still, changes nothing; its word that it holds nothing lets Back go
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, true))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, false))
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.close()
    }

    @Test
    fun `a gesture cancelled while the row is placed lets no keyboard open, and Back stays the screen's`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        assertThat(row.placedFor).hasSize(1)
        // A hold (its actions open) or a flick the list took, before the row stood still
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_CANCEL)
        row.place()
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.close()
    }

    @Test
    fun `a gesture cancelled after a tap, a hold's or the list's, leaves no tap for a field or the keyboard`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        // A finger held on the post next: the actions opened and the post heard a cancel
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_CANCEL)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, true))
        runCurrent()
        assertThat(row.placedFor).isEmpty()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        world.close()
    }

    @Test
    fun `a field is taken until a second after the tap, not a millisecond more`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        advanceTimeBy(1_000)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        assertThat(row.placedFor).hasSize(1)
        world.touch("a", row)
        world.touch("a", row, MotionEvent.ACTION_UP)
        advanceTimeBy(1_001)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        assertThat(row.placedFor).hasSize(1)
        world.close()
    }

    @Test
    fun `the row whose page holds the keyboard keeps itself in sight, until the keyboard goes`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(row.isKeptInSight).isFalse()
        typeIn(world, row)
        assertThat(row.isKeptInSight).isTrue()
        world.registry.dropKeyboard()
        assertThat(row.isKeptInSight).isFalse()
        // The page let it go itself
        typeIn(world, row)
        world.slots.inputEvents.emit(SpiralPostsRelay.Input.Keyboard(0, false))
        runCurrent()
        assertThat(row.isKeptInSight).isFalse()
        // Its row left the list
        typeIn(world, row)
        world.registry.detach(world.id("a"), row)
        runCurrent()
        assertThat(row.isKeptInSight).isFalse()
        world.close()
    }

    @Test
    fun `a page that stops showing where it took the keyboard lets it go, and Back is the screen's again`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        // Its row left the list with the keyboard up
        typeIn(world, row)
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        world.registry.detach(world.id("a"), row)
        runCurrent()
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        assertThat(world.slots.calls).contains("blur 0")
        world.close()

        // Covered by another screen
        val covered = SpiralPostWorld(this)
        val coveredRow = ready(covered)
        typeIn(covered, coveredRow)
        covered.registry.setCovered(true)
        assertThat(covered.registry.holdsKeyboard.value).isFalse()
        covered.close()

        // Opened full screen: the field it had in the row isn't the viewer's
        val opened = SpiralPostWorld(this)
        val openedRow = ready(opened)
        typeIn(opened, openedRow)
        assertThat(opened.registry.expand(opened.id("a"))).isTrue()
        opened.registry.viewerMoved(opened.id("a"), FakeSpiralPostRow("viewer", opened.slots.calls, width = 1_080, height = 2_000))
        runCurrent()
        assertThat(opened.registry.holdsKeyboard.value).isFalse()
        opened.close()
    }

    @Test
    fun `a gesture whose post stops showing mid-way still has its cancel reach the app, and nothing else of it does`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        assertThat(world.touch("a", row)).isTrue()
        world.registry.setCovered(true)
        assertThat(world.touch("a", row, MotionEvent.ACTION_MOVE)).isFalse()
        assertThat(world.touch("a", row, MotionEvent.ACTION_CANCEL)).isTrue()
        assertThat(world.slots.touches).containsExactly(0 to MotionEvent.ACTION_DOWN, 0 to MotionEvent.ACTION_CANCEL).inOrder()
        world.close()
        // Stopped: there is no app to tell
        assertThat(world.touch("a", row, MotionEvent.ACTION_CANCEL)).isFalse()
    }

    /** A tap on [row] that reached its post's field, which the row can't keep above the keyboard (a room in landscape). */
    private fun TestScope.tapFieldThatDoesNotFit(world: SpiralPostWorld, row: FakeSpiralPostRow) {
        row.fitsAboveKeyboard = false
        assertThat(world.touch("a", row)).isTrue()
        assertThat(world.touch("a", row, MotionEvent.ACTION_UP)).isTrue()
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
    }

    /** The timeline opens [world]'s post full screen, as it does for the registry's ask, and the viewer lays out. */
    private fun TestScope.openViewer(world: SpiralPostWorld): FakeSpiralPostRow {
        assertThat(world.registry.expand(world.id("a"))).isTrue()
        val viewer = FakeSpiralPostRow("viewer", world.slots.calls, width = 2_400, height = 1_080)
        world.registry.viewerMoved(world.id("a"), viewer)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        return viewer
    }

    @Test
    fun `a field its row can't keep above the keyboard opens the post full screen, which takes the input, and a tap there opens the keyboard`() = runTest {
        val world = SpiralPostWorld(this)
        val asks = mutableListOf<String>()
        backgroundScope.launch { world.registry.expandAsks.collect { asks += it.value } }
        val row = ready(world)
        tapFieldThatDoesNotFit(world, row)
        // Nothing moves in the list and no keyboard opens over the row: it would close again as the row leaves the list
        assertThat(row.placedFor).isEmpty()
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        assertThat(world.registry.holdsKeyboard.value).isFalse()
        assertThat(asks).containsExactly("\$a")
        // Shown ready full screen: the viewer takes the input (the page holds its field again), and no keyboard opens by itself
        val viewer = openViewer(world)
        assertThat(viewer.inputsTaken).isEqualTo(1)
        assertThat(world.slots.calls).doesNotContain("keyboard 0")
        // The reader's tap on the field there: placed in the viewer like any field of it, and the keyboard opens
        advanceTimeBy(300)
        assertThat(world.touch("a", viewer)).isTrue()
        assertThat(world.touch("a", viewer, MotionEvent.ACTION_UP)).isTrue()
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 300, 400, 350)))
        runCurrent()
        assertThat(viewer.placedFor).containsExactly(SpiralPostField(0, 300, 400, 350))
        viewer.place()
        assertThat(world.slots.calls.last()).isEqualTo("keyboard 0")
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        // Back drops the keyboard first; the viewer closes after, and the row is the post's again
        world.registry.dropKeyboard()
        assertThat(world.slots.calls.last()).isEqualTo("blur 0")
        world.registry.collapse()
        runCurrent()
        assertThat(world.touch("a", row)).isTrue()
        world.close()
    }

    @Test
    fun `a post opened for its field takes the input only once its page has drawn in the viewer`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        tapFieldThatDoesNotFit(world, row)
        // Its page lays out at the viewer's size and draws: until it has, the input stays where it is
        val hold = CompletableDeferred<Unit>()
        world.slots.revealHold = hold
        assertThat(world.registry.expand(world.id("a"))).isTrue()
        val viewer = FakeSpiralPostRow("viewer", world.slots.calls, width = 2_400, height = 1_080)
        world.registry.viewerMoved(world.id("a"), viewer)
        runCurrent()
        assertThat(viewer.inputsTaken).isEqualTo(0)
        hold.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(viewer.inputsTaken).isEqualTo(1)
        world.close()
    }

    @Test
    fun `a post opened for its field takes the input there once, and only for a tap still standing, not long after it`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        tapFieldThatDoesNotFit(world, row)
        openViewer(world)
        // Opened again later, by its button: an old tap takes nothing
        world.registry.collapse()
        runCurrent()
        openViewer(world)
        assertThat(world.slots.calls.count { it == "take input viewer" }).isEqualTo(1)
        world.registry.collapse()
        runCurrent()
        // A hold since the tap (its cancel opened the message's actions): the viewer opens without taking the input
        world.slots.calls.clear()
        advanceTimeBy(100)
        tapFieldThatDoesNotFit(world, row)
        assertThat(world.touch("a", row, MotionEvent.ACTION_CANCEL)).isTrue()
        openViewer(world)
        assertThat(world.slots.calls).doesNotContain("take input viewer")
        world.registry.collapse()
        runCurrent()
        // A viewer that opens only long after the tap takes nothing either
        world.slots.calls.clear()
        advanceTimeBy(100)
        tapFieldThatDoesNotFit(world, row)
        advanceTimeBy(SpiralPostRegistry.FIELD_MOVE_WITHIN_MILLIS + 1)
        openViewer(world)
        assertThat(world.slots.calls).doesNotContain("take input viewer")
        world.close()
    }

    @Test
    fun `an ask to move a field that the viewer refused, or whose app went, is spent`() = runTest {
        val world = SpiralPostWorld(this)
        val row = ready(world)
        ready(world, "b")
        tapFieldThatDoesNotFit(world, row)
        // Another post is full screen when the ask comes: refused, and the ask is spent
        assertThat(world.registry.expand(world.id("b"))).isTrue()
        runCurrent()
        assertThat(world.registry.expand(world.id("a"))).isFalse()
        world.registry.collapse()
        runCurrent()
        // Opened by its button a moment later, within the move's time: the reader's own viewer takes no input for the old tap
        val viewer = openViewer(world)
        assertThat(viewer.inputsTaken).isEqualTo(0)
        world.registry.collapse()
        runCurrent()
        // An app that leaves its slot between the ask and the viewer (here restyled, back at once) takes its ask with it
        advanceTimeBy(100)
        tapFieldThatDoesNotFit(world, row)
        world.slots.die(0, SpiralGoneReason.Restyled)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(openViewer(world).inputsTaken).isEqualTo(0)
        world.close()
    }

    @Test
    fun `a field in the viewer is placed there, whatever the viewer measures`() = runTest {
        val world = SpiralPostWorld(this)
        val asks = mutableListOf<String>()
        backgroundScope.launch { world.registry.expandAsks.collect { asks += it.value } }
        ready(world)
        val viewer = openViewer(world)
        viewer.fitsAboveKeyboard = false
        assertThat(world.touch("a", viewer)).isTrue()
        assertThat(world.touch("a", viewer, MotionEvent.ACTION_UP)).isTrue()
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        assertThat(viewer.placedFor).hasSize(1)
        assertThat(asks).isEmpty()
        world.close()
    }

    private companion object {
        const val SETTLED = SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10
    }
}
