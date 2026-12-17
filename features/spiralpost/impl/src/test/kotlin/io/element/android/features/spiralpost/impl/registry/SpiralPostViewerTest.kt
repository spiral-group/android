/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The full-screen viewer and haptics against fake slots (W9 § 4.4, § 4.8, § 8.8; iOS `SpiralAppPostFrame`'s viewer): the running app moves
 * into the viewer and back, never restarted; nothing else runs meanwhile; a haptic plays only where the reader sees the post.
 */
class SpiralPostViewerTest {
    @Test
    fun `the viewer takes the running app from its row and gives the same app back`() = runTest {
        val world = readyWorld("a")
        world.slots.calls.clear()
        assertThat(world.sessions.getValue("a").personAsks).isEqualTo(0)
        assertThat(world.registry.expand(world.id("a"))).isTrue()
        // Open full screen is the person asking for the post: a read of its actions now (W9 § 6.9)
        assertThat(world.sessions.getValue("a").personAsks).isEqualTo(1)
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        assertThat(world.state("a").isExpanded).isTrue()
        val viewer = world.viewer("a")
        runCurrent()
        assertThat(world.slots.calls).containsAtLeast("viewport 0 expanded 1.0", "open 0", "present viewer", "reveal 0").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(viewer.shown).isNotNull()

        world.slots.calls.clear()
        world.registry.collapse()
        runCurrent()
        assertThat(world.slots.calls).containsAtLeast("viewport 0 row 1.0", "open 0", "present a", "reveal 0").inOrder()
        assertThat(world.slots.calls.filter { it.startsWith("mount") || it.startsWith("unmount") }).isEmpty()
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(viewer.shown).isNull()
        assertThat(world.registry.expanded.value).isNull()
        assertThat(world.state("a").isExpanded).isFalse()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a slot's app is told the part of its row that shows, and all of it in the viewer`() = runTest {
        val world = readyWorld("a")
        val row = world.rows.getValue("a")
        // Its top under the room's bar
        world.registry.moved(world.id("a"), row, seen = 0.7, top = 40, shown = 120 until 400)
        runCurrent()
        assertThat(world.slots.shown.last()).isEqualTo(0 to (120 until 400))
        // Told once per change, not per frame of a scroll
        val told = world.slots.shown.size
        world.registry.moved(world.id("a"), row, seen = 0.7, top = 40, shown = 120 until 400)
        runCurrent()
        assertThat(world.slots.shown).hasSize(told)
        assertThat(world.registry.expand(world.id("a"))).isTrue()
        world.viewer("a")
        runCurrent()
        assertThat(world.slots.shown.last()).isEqualTo(0 to null)
        world.registry.collapse()
        runCurrent()
        assertThat(world.slots.shown.last()).isEqualTo(0 to (120 until 400))
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 200)
        runCurrent()
        assertThat(world.slots.shown.last()).isEqualTo(0 to null)
        world.close()
    }

    @Test
    fun `a post that isn't showing its app doesn't open full screen`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        // Not settled yet: its card
        assertThat(world.registry.expand(world.id("a"))).isFalse()
        assertThat(world.registry.expand(world.id("nobody"))).isFalse()
        // Starting
        world.slots.hold = CompletableDeferred()
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Loading)
        assertThat(world.registry.expand(world.id("a"))).isFalse()
        world.slots.hold!!.complete(Unit)
        runCurrent()
        // Running but away: out of sight, its page paused
        world.registry.moved(world.id("a"), world.rows.getValue("a"), seen = 0.0, top = 3_000)
        advanceTimeBy(SpiralPostRegistry.STILL_AFTER_MILLIS + SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        assertThat(world.registry.expand(world.id("a"))).isFalse()
        assertThat(world.registry.expanded.value).isNull()
        world.close()
    }

    @Test
    fun `one post at a time opens, and none while the timeline is away`() = runTest {
        val world = readyWorld("a", "b")
        assertThat(world.registry.expand(world.id("a"))).isTrue()
        assertThat(world.registry.expand(world.id("b"))).isFalse()
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        world.registry.collapse()
        runCurrent()
        world.registry.setForeground(false)
        assertThat(world.registry.expand(world.id("b"))).isFalse()
        world.close()
    }

    @Test
    fun `no picture is taken of the full-screen page, so the row never shows a slice of it`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        world.slots.pictures.clear()
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS * 4)
        runCurrent()
        world.registry.setForeground(false)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(world.slots.pictures).isEmpty()
        world.close()
    }

    @Test
    fun `a new row of the open post leaves the viewer showing it`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        val viewer = world.viewer("a")
        runCurrent()
        world.show("a", rowName = "a2")
        runCurrent()
        assertThat(viewer.shown).isNotNull()
        assertThat(viewer.cleared).isEqualTo(0)
        world.close()
    }

    @Test
    fun `the viewer closed by its app going wakes the others at once`() = runTest {
        val world = readyWorld("a", "b")
        world.registry.expand(world.id("b"))
        world.viewer("b")
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        world.slots.calls.clear()
        world.slots.die(1, SpiralGoneReason.Crashed)
        // No watchdog beat in between
        runCurrent()
        assertThat(world.slots.calls).contains("visible 0 true")
        world.close()
    }

    @Test
    fun `no haptic while the timeline goes away`() = runTest {
        val world = readyWorld("a")
        val row = world.rows.getValue("a")
        val instance = world.slots.bindings.getValue(0).instance
        // Going away takes its pictures first: the app still runs meanwhile
        world.slots.pictureHold = CompletableDeferred()
        world.registry.setForeground(false)
        runCurrent()
        instance.playHaptic(SpiralHapticStrength.Heavy)
        runCurrent()
        assertThat(row.haptics).isEmpty()
        world.slots.pictureHold!!.complete(Unit)
        world.close()
    }

    @Test
    fun `while a post is open the others pause and none starts, and after it they come back`() = runTest {
        val world = readyWorld("a", "b")
        world.registry.expand(world.id("b"))
        world.viewer("b")
        runCurrent()
        assertThat(world.slots.calls).contains("visible 0 false")
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        world.show("c", top = 900)
        advanceTimeBy(SETTLED + SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).doesNotContain("c")

        world.slots.calls.clear()
        world.registry.collapse()
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.calls).contains("visible 0 true")
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.slots.mounts.map { it.second }).contains("c")
        world.close()
    }

    @Test
    fun `the open post is kept through a memory warning and gives way to nobody`() = runTest {
        val world = readyWorld("a", maxLive = 1)
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        // Its row out of sight under the viewer: the viewer alone keeps it
        world.registry.moved(world.id("a"), world.rows.getValue("a"), seen = 0.0, top = 3_000)
        world.registry.onMemoryWarning()
        world.show("b", top = 900)
        advanceTimeBy(SETTLED + SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.slots.calls).doesNotContain("unmount 0")
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a")
        assertThat(world.state("b").waitsForTap).isFalse()
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        world.close()
    }

    @Test
    fun `the app's own ask reaches the timeline, and after the viewer closes it needs a new touch`() = runTest {
        val world = readyWorld("a")
        val asks = mutableListOf<String>()
        backgroundScope.launch { world.registry.expandAsks.collect { asks += it.value } }
        runCurrent()
        val instance = world.slots.bindings.getValue(0).instance
        instance.requestExpand()
        runCurrent()
        assertThat(asks).containsExactly("\$a")

        instance.activation.recordTouch()
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        world.registry.collapse()
        runCurrent()
        // The close is told to the crate's touches, which then let the touch that opened it buy no second expand (post-touches vectors)
        val names = world.touchesMade.last().calls.map { it.first }
        assertThat(names).containsAtLeast("record", "viewerClosed").inOrder()
        assertThat(names.last()).isEqualTo("viewerClosed")
        world.close()
    }

    @Test
    fun `the open app dying closes the viewer, and its row shows its card until it runs again`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        val viewer = world.viewer("a")
        runCurrent()
        world.slots.die(0, SpiralGoneReason.Crashed)
        runCurrent()
        assertThat(world.registry.expanded.value).isNull()
        assertThat(world.state("a").isExpanded).isFalse()
        assertThat(viewer.shown).isNull()
        world.close()
    }

    @Test
    fun `the room covered closes the viewer`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        world.registry.setCovered(true)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(world.registry.expanded.value).isNull()
        assertThat(world.slots.calls).contains("unmount 0")
        world.close()
    }

    @Test
    fun `a haptic plays where the reader sees the post, and nowhere else`() = runTest {
        val world = readyWorld("a")
        val row = world.rows.getValue("a")
        val instance = world.slots.bindings.getValue(0).instance
        instance.playHaptic(SpiralHapticStrength.Heavy)
        runCurrent()
        assertThat(row.haptics).containsExactly(SpiralHapticStrength.Heavy)

        world.registry.moved(world.id("a"), row, seen = 0.0, top = 3_000)
        instance.playHaptic(SpiralHapticStrength.Medium)
        runCurrent()
        assertThat(row.haptics).containsExactly(SpiralHapticStrength.Heavy)

        world.registry.moved(world.id("a"), row, seen = 1.0, top = 100)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.expand(world.id("a"))
        val viewer = world.viewer("a")
        runCurrent()
        instance.playHaptic(SpiralHapticStrength.Success)
        runCurrent()
        assertThat(viewer.haptics).containsExactly(SpiralHapticStrength.Success)
        assertThat(row.haptics).containsExactly(SpiralHapticStrength.Heavy)
        world.close()
    }

    @Test
    fun `a theme switch keeps the viewer open, the post mounted again in it, still full screen`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        val viewer = world.viewer("a")
        runCurrent()
        world.slots.calls.clear()
        // Dark mode turns on: the slot is opened again in the viewer's new theme
        viewer.isDark = true
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.slots.calls).contains("open 0 dark")
        // `:posts` made the slot's WebView anew in it
        world.slots.die(0, SpiralGoneReason.Restyled)
        runCurrent()

        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        assertThat(world.state("a").isExpanded).isTrue()
        assertThat(world.slots.calls).containsAtLeast("present viewer", "mount 0 a", "viewport 0 expanded 1.0").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(viewer.shown).isNotNull()

        // And back to light, the same way
        world.slots.calls.clear()
        viewer.isDark = false
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        world.slots.die(0, SpiralGoneReason.Restyled)
        runCurrent()
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        assertThat(world.slots.calls).containsAtLeast("open 0", "present viewer", "mount 0 a", "viewport 0 expanded 1.0").inOrder()
        world.close()
    }

    @Test
    fun `a theme switch whose page is found gone before its end is told keeps the viewer open, and the post mounted in it`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        val viewer = world.viewer("a")
        runCurrent()
        world.slots.calls.clear()
        // As on the phone: `:posts` drops the page as it opens the slot in the new theme, so the reveal in the viewer finds no page
        // before the slot's `gone` says why
        world.slots.revealOutcomes.addLast(SpiralRevealOutcome.NotMounted)
        viewer.isDark = true
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        world.slots.die(0, SpiralGoneReason.Restyled)
        advanceTimeBy(SpiralPostRegistry.STILL_AFTER_MILLIS)
        runCurrent()

        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        assertThat(world.slots.calls).containsAtLeast("open 0 dark", "present viewer", "mount 0 a", "viewport 0 expanded 1.0").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a page found gone in the viewer that then crashed closes the viewer`() = runTest {
        val world = foundGoneInViewer()
        // Straight after: the interruption's new start hasn't taken a slot yet, so only the lost mount's death can close the viewer
        world.slots.die(0, SpiralGoneReason.Crashed)
        runCurrent()

        assertThat(world.registry.expanded.value).isNull()
        world.close()
    }

    @Test
    fun `a page found gone in the viewer as the posts process went closes the viewer`() = runTest {
        val world = foundGoneInViewer()
        world.slots.die(0, SpiralGoneReason.ProcessDied)
        runCurrent()

        assertThat(world.registry.expanded.value).isNull()
        assertThat(world.state("a").isExpanded).isFalse()
        world.close()
    }

    @Test
    fun `a page found gone in the viewer whose slot never says why is mounted in the viewer again, not left loading`() = runTest {
        val world = foundGoneInViewer()
        world.slots.calls.clear()
        // No `gone` ever comes: the interruption starts it again on its own
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()

        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        assertThat(world.slots.calls).containsAtLeast("present viewer", "mount 0 a", "viewport 0 expanded 1.0").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    /** «a» open full screen, its page found gone by the reveal after a theme switch, and nothing else yet: the slot's end still to come. */
    private fun TestScope.foundGoneInViewer(): SpiralPostWorld {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        val viewer = world.viewer("a")
        runCurrent()
        world.slots.revealOutcomes.addLast(SpiralRevealOutcome.NotMounted)
        viewer.isDark = true
        // Up to the watchdog's beat that opens the slot in the new theme and asks the viewer's reveal, and no further
        while (world.slots.revealOutcomes.isNotEmpty()) {
            advanceTimeBy(10)
            runCurrent()
        }
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        assertThat(world.state("a").phase).isNotEqualTo(Phase.Ready)
        return world
    }

    @Test
    fun `a row let go of during a theme switch still has its post mounted again in the open viewer`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        world.slots.calls.clear()
        world.artifacts.holdEvery = CompletableDeferred()
        world.slots.die(0, SpiralGoneReason.Restyled)
        runCurrent()
        // The list under the viewer lays out anew in the new theme: the post's row goes
        world.registry.detach(world.id("a"), world.rows.getValue("a"))
        world.artifacts.holdEvery!!.complete(Unit)
        advanceTimeBy(SpiralPostRegistry.STILL_AFTER_MILLIS)
        runCurrent()

        assertThat(world.slots.calls).containsAtLeast("present viewer", "mount 0 a", "viewport 0 expanded 1.0").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.registry.expanded.value).isEqualTo(world.id("a"))
        world.close()
    }

    @Test
    fun `a theme switch whose new mount is turned back closes the viewer rather than leave it loading`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        world.artifacts.final["sha-a"] = SpiralArtifactOutcome.Refused
        world.slots.die(0, SpiralGoneReason.Restyled)
        runCurrent()

        assertThat(world.registry.expanded.value).isNull()
        assertThat(world.state("a").isExpanded).isFalse()
        assertThat(world.state("a").phase).isNotEqualTo(Phase.Loading)
        world.close()
    }

    @Test
    fun `a viewer laid out anew between a theme switch's two apps is where the new one goes`() = runTest {
        val world = readyWorld("a")
        world.registry.expand(world.id("a"))
        world.viewer("a")
        runCurrent()
        world.slots.calls.clear()
        world.artifacts.holdEvery = CompletableDeferred()
        world.slots.die(0, SpiralGoneReason.Restyled)
        runCurrent()
        // The viewer's screen is made again in the new theme
        val again = FakeSpiralPostRow("viewer again", world.slots.calls, width = 1_080, height = 2_000)
        world.registry.viewerMoved(world.id("a"), again)
        world.artifacts.holdEvery!!.complete(Unit)
        advanceTimeBy(SpiralPostRegistry.STILL_AFTER_MILLIS)
        runCurrent()

        assertThat(world.slots.calls).containsAtLeast("present viewer again", "mount 0 a").inOrder()
        assertThat(world.slots.calls).doesNotContain("present viewer")
        assertThat(again.shown).isNotNull()
        world.close()
    }

    /** [names] shown and running, one above the other. */
    private fun TestScope.readyWorld(vararg names: String, maxLive: Int = 4): SpiralPostWorld {
        val world = SpiralPostWorld(this, maxLive)
        names.forEachIndexed { index, name -> world.show(name, top = 100 + index * 700) }
        advanceTimeBy(SETTLED)
        runCurrent()
        names.forEach { assertThat(world.state(it).phase).isEqualTo(Phase.Ready) }
        return world
    }

    /** The viewer of [name], laid out full screen. */
    private fun SpiralPostWorld.viewer(name: String): FakeSpiralPostRow {
        val viewer = FakeSpiralPostRow("viewer", slots.calls, width = 1_080, height = 2_000)
        registry.viewerMoved(id(name), viewer)
        return viewer
    }

    private companion object {
        const val SETTLED = SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10
    }
}
