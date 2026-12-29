/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.test.spiral.posts.aMount
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The registry against fake slots (W9 § 4.5, § 4.6, § 8.3; iOS `SpiralAppHostRegistryTests`, `SpiralAppPostLifecycleTests`): one test
 * per lifecycle rule, no WebView anywhere.
 */
class SpiralPostRegistryTest {
    @Test
    fun `a post flicked past never costs a slot`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a", top = 300)
        advanceTimeBy(100)
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 100)
        advanceTimeBy(100)
        world.registry.detach(world.id("a"), row)
        advanceTimeBy(2_000)
        assertThat(world.slots.calls.filter { it.startsWith("open") }).isEmpty()
        assertThat(world.slots.mounts).isEmpty()
        world.close()
    }

    @Test
    fun `a post refused for coming in the clear stops, frees its slot unkept, and never starts again`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.registry.refuse(world.id("a"))
        runCurrent()
        assertThat(world.slots.calls).contains("unmount 0")
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        // Scrolled again, back in sight, the app back from the background, Retry: none starts it again
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 120)
        world.registry.setForeground(false)
        world.registry.setForeground(true)
        world.registry.retry(world.id("a"))
        advanceTimeBy(SETTLED * 4)
        runCurrent()
        assertThat(world.slots.mounts.count { it.second == "a" }).isEqualTo(1)
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        world.close()
    }

    @Test
    fun `a post that stays is mounted after its row was given the surface`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.calls).containsAtLeast("open 0", "present a", "visible 0 true", "mount 0 a").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `scrolling past many posts never opens more slots than the cap`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 2)
        var mostOpen = 0
        repeat(12) { index ->
            val name = "p$index"
            val row = world.show(name, top = 100)
            advanceTimeBy(SETTLED)
            runCurrent()
            mostOpen = maxOf(mostOpen, world.slots.open.size)
            world.registry.detach(world.id(name), row)
            runCurrent()
            mostOpen = maxOf(mostOpen, world.slots.open.size)
        }
        assertThat(world.slots.mounts.size).isEqualTo(12)
        assertThat(mostOpen).isAtMost(2)
        assertThat(world.registry.openSlots).isAtMost(2)
        world.close()
    }

    @Test
    fun `a row that leaves keeps its app, paused, and the next row takes it back`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        assertThat(world.slots.calls).doesNotContain("unmount 0")
        assertThat(world.slots.calls.last()).isEqualTo("visible 0 false")
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        world.slots.calls.clear()
        world.show("a", rowName = "a2")
        runCurrent()
        assertThat(world.slots.calls).containsExactly("open 0", "present a2", "visible 0 true", "reveal 0").inOrder()
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a post no app would give way to says tap to open, and a tap takes the least seen slot at once`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.show("a", seen = 0.7)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.show("b", seen = 0.6, top = 900)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("a").waitsForTap).isFalse()
        assertThat(world.state("b").waitsForTap).isTrue()
        assertThat(world.state("b").phase).isEqualTo(Phase.Waiting)
        world.registry.tapToOpen(world.id("b"))
        runCurrent()
        // No settle: the reader asked
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b").inOrder()
        assertThat(world.state("b").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("b").waitsForTap).isFalse()
        // The tapped post keeps its slot while it is seen, so a, now the one waiting, gets no tap of its own over it
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SETTLED)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b").inOrder()
        assertThat(world.state("a").waitsForTap).isFalse()
        world.close()
    }

    @Test
    fun `a post waiting for a tap stops saying so when it leaves sight`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.show("a", seen = 0.7)
        advanceTimeBy(SETTLED)
        runCurrent()
        val b = world.show("b", seen = 0.6, top = 900)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("b").waitsForTap).isTrue()
        world.registry.moved(world.id("b"), b, seen = 0.0, top = 3_000)
        assertThat(world.state("b").waitsForTap).isFalse()
        world.registry.moved(world.id("b"), b, seen = 0.6, top = 900)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("b").waitsForTap).isTrue()
        world.registry.detach(world.id("b"), b)
        assertThat(world.state("b").waitsForTap).isFalse()
        world.close()
    }

    @Test
    fun `retry starts a failed post now, past its back-off, and keeps the failure until a start works`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.unavailable += "sha-a"
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.artifacts.unavailable.clear()
        world.artifacts.holdEvery = CompletableDeferred()
        // Well inside the 2 s back-off
        advanceTimeBy(100)
        world.registry.retry(world.id("a"))
        runCurrent()
        assertThat(world.artifacts.asked).isEqualTo(2)
        // On its way: the card still says why, with Retry held, and a second Retry starts nothing more
        assertThat(world.state("a").phase).isEqualTo(Phase.Loading)
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.registry.retry(world.id("a"))
        runCurrent()
        assertThat(world.artifacts.asked).isEqualTo(2)
        world.artifacts.holdEvery!!.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("a").failure).isNull()
        // Running: Retry leaves it alone, but for a read of its actions, the person's, told to the room's feed (W9 § 6.9)
        val asked = world.asked.size
        world.registry.retry(world.id("a"))
        runCurrent()
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(world.asked).hasSize(asked + 1)
        assertThat(world.asked.last()).isEqualTo(world.id("a"))
        world.close()
    }

    @Test
    fun `a retry on a post with no session still asks the room's feed for a read now`() = runTest {
        val world = SpiralPostWorld(this)
        world.phone.value = SpiralPostFallback.PhoneCannotPlay
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.retry(world.id("a"))
        runCurrent()
        assertThat(world.sessions).isEmpty()
        assertThat(world.asked).containsExactly(world.id("a"))
        world.close()
    }

    @Test
    fun `a mount that failed fails to start, and retry asks again`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.outcomes += SpiralMountOutcome.Failed
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.registry.retry(world.id("a"))
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a post that wedged twice drops its failure, offers no retry, and a blip doesn't give it one`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.die(0, SpiralGoneReason.Wedged)
        // Its next start fails: the card says so
        world.artifacts.unavailable += "sha-a"
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        // Retry, and the host wedges again while that start is on its way: the failure is still on the card until then
        world.artifacts.unavailable.clear()
        world.slots.hold = CompletableDeferred()
        world.registry.retry(world.id("a"))
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.slots.die(0, SpiralGoneReason.Wedged)
        world.slots.hold = null
        advanceTimeBy(SETTLED)
        runCurrent()
        // Nothing starts it again until the app comes back: no failure offers a Retry that would start nothing
        assertThat(world.state("a").failure).isNull()
        val mounts = world.slots.mounts.size
        world.registry.retry(world.id("a"))
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(mounts)
        // `:posts` failing for a moment marks the posts that wait, not this one
        world.slots.state.value = SpiralPostsRelay.State.NotLive("proxy: IllegalStateException", isWebViewRefused = false, isTransient = true)
        runCurrent()
        assertThat(world.state("a").failure).isNull()
        world.close()
    }

    @Test
    fun `posts that failed for a moment say try again, retry binds now, and they start once posts are live`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.state.value = SpiralPostsRelay.State.NotLive("the posts service couldn't be bound", isWebViewRefused = false, isTransient = true)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.Temporary)
        assertThat(world.slots.mounts).isEmpty()
        // A post that comes into the list meanwhile says so too
        world.show("b", top = 900)
        assertThat(world.state("b").failure).isEqualTo(SpiralPostFailure.Temporary)
        world.registry.retry(world.id("a"))
        assertThat(world.slots.calls).contains("retry")
        world.slots.state.value = SpiralPostsRelay.State.Live
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("a").failure).isNull()
        assertThat(world.state("b").failure).isNull()
        world.close()
    }

    @Test
    fun `a refusal for good is not a failure of the post`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.state.value = SpiralPostsRelay.State.NotLive("probe: an inet socket opened", isWebViewRefused = false)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isNull()
        world.registry.retry(world.id("a"))
        assertThat(world.slots.calls).doesNotContain("retry")
        world.close()
    }

    @Test
    fun `retry on a failed post while every slot is held is the reader's ask, as a tap`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.artifacts.unavailable += "sha-b"
        world.show("b", seen = 0.6, top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("b").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.artifacts.unavailable.clear()
        world.show("a", seen = 1.0)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        // a is seen more than b by more than the margin: only the reader's ask makes it give way
        world.registry.retry(world.id("b"))
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b").inOrder()
        assertThat(world.state("b").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("b").failure).isNull()
        world.close()
    }

    @Test
    fun `a blip of posts' process leaves no try again behind once it is live, on posts off screen or waiting`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.show("a", seen = 0.7)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.show("b", seen = 0.6, top = 900)
        val c = world.show("c", seen = 0.5, top = 1_500)
        world.registry.moved(world.id("c"), c, seen = 0.0, top = 3_000)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("b").waitsForTap).isTrue()
        world.slots.state.value = SpiralPostsRelay.State.NotLive("proxy: IllegalStateException", isWebViewRefused = false, isTransient = true)
        runCurrent()
        assertThat(world.state("b").failure).isEqualTo(SpiralPostFailure.Temporary)
        assertThat(world.state("c").failure).isEqualTo(SpiralPostFailure.Temporary)
        world.slots.state.value = SpiralPostsRelay.State.Live
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        // Neither started (no room, out of sight), and neither failed: the blip's word is taken back
        assertThat(world.state("b").failure).isNull()
        assertThat(world.state("c").failure).isNull()
        world.close()
    }

    @Test
    fun `one ask buys one eviction, a start that fails after it doesn't evict again on its own`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.artifacts.unavailable += "sha-b"
        world.show("b", seen = 0.6, top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.artifacts.unavailable.clear()
        world.show("a", seen = 1.0)
        advanceTimeBy(SETTLED)
        runCurrent()
        // Retry takes a's slot, and b's start fails there
        world.slots.outcomes += SpiralMountOutcome.Failed
        world.registry.retry(world.id("b"))
        runCurrent()
        assertThat(world.state("b").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        // a comes back; b's back-off passes, many beats go by: a keeps its slot
        advanceTimeBy(30_000)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b", "a").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a refusal heard during a blip is not taken back when posts are live again`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.holdEvery = CompletableDeferred()
        world.slots.outcomes += SpiralMountOutcome.Refused
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Loading)
        // posts' process fails for a moment while a's start is on its way, before a has a slot
        world.slots.state.value = SpiralPostsRelay.State.NotLive("proxy: IllegalStateException", isWebViewRefused = false, isTransient = true)
        runCurrent()
        world.artifacts.holdEvery!!.complete(Unit)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.slots.state.value = SpiralPostsRelay.State.Live
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.close()
    }

    @Test
    fun `a newcomer waits rather than evicting an app the reader can see`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.show("a", seen = 0.7)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.show("b", seen = 0.3, top = 900)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a")
        assertThat(world.state("b").phase).isEqualTo(Phase.Waiting)
        world.close()
    }

    @Test
    fun `an app nobody can see gives way to one the reader can barely see`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        val a = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.moved(world.id("a"), a, seen = 0.0, top = -2_000)
        world.show("b", seen = 0.1, top = 1_700)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b").inOrder()
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        assertThat(world.state("b").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a waiting post is mounted when a row leaves`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        val a = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.show("b", seen = 0.5, top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a")
        world.registry.detach(world.id("a"), a)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b").inOrder()
        world.close()
    }

    @Test
    fun `a given-back slot is parked and reused warm, and the pool parks two at most`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        val a = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), a)
        world.show("b")
        advanceTimeBy(SETTLED)
        runCurrent()
        // The same slot, never closed: b runs in a's warm WebView
        assertThat(world.slots.mounts).containsExactly(0 to "a", 0 to "b").inOrder()
        assertThat(world.slots.calls.filter { it.startsWith("close") }).isEmpty()
        world.close()

        val wide = SpiralPostWorld(this, maxLive = 4)
        listOf("c", "d", "e").forEachIndexed { index, name -> wide.show(name, top = index * 500) }
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(wide.slots.open).hasSize(3)
        // Three edits at once whose new artifacts never come: three apps stop together
        wide.artifacts.hold = CompletableDeferred()
        listOf("c", "d", "e").forEach { wide.show(it, sha = "edited-$it") }
        runCurrent()
        assertThat(wide.registry.liveSlots).isEqualTo(0)
        assertThat(wide.slots.open).hasSize(2)
        assertThat(wide.slots.calls.filter { it.startsWith("close") }).hasSize(1)
        wide.close()
    }

    @Test
    fun `a room under our sheet runs nothing, drains the pool and comes back after`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        world.show("b", top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.open).hasSize(2)
        world.registry.setCovered(true)
        runCurrent()
        assertThat(world.slots.open).isEmpty()
        assertThat(world.registry.openSlots).isEqualTo(0)
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        // Nothing starts under the sheet
        advanceTimeBy(5_000)
        assertThat(world.slots.mounts).hasSize(2)
        world.registry.setCovered(false)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(4)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `the background stops every app and the foreground forgives failures and marks sessions stale`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.unavailable += "sha-a"
        world.show("a")
        world.show("b", top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        assertThat(world.slots.open).hasSize(1)
        world.registry.setForeground(false)
        runCurrent()
        assertThat(world.slots.open).isEmpty()
        world.artifacts.unavailable.clear()
        world.registry.setForeground(true)
        advanceTimeBy(SETTLED)
        runCurrent()
        // a's back-off (2 s) was forgiven: it starts at once
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("a").failure).isNull()
        assertThat(world.sessions.getValue("b").staleMarks).isEqualTo(1)
        world.close()
    }

    @Test
    fun `a memory warning stops every app not in sight and drains the pool`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        val b = world.show("b", top = 900)
        world.show("c", top = 1_400)
        advanceTimeBy(SETTLED)
        runCurrent()
        // c's app stops for an edit whose artifact never comes: its slot is parked
        world.artifacts.hold = CompletableDeferred()
        world.show("c", sha = "edited-c", top = 1_400)
        world.registry.moved(world.id("b"), b, seen = 0.0, top = 3_000)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(world.slots.open).hasSize(3)
        world.registry.onMemoryWarning()
        runCurrent()
        assertThat(world.slots.open).containsExactly(0)
        assertThat(world.slots.mounted).containsExactly(0, "a")
        assertThat(world.sessions.getValue("b").stops).isEqualTo(1)
        assertThat(world.sessions.getValue("a").stops).isEqualTo(0)
        world.close()
    }

    @Test
    fun `leaving the timeline closes every slot and gives every session back`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        world.show("b", top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.close()
        runCurrent()
        assertThat(world.slots.open).isEmpty()
        assertThat(world.slots.calls.last()).isEqualTo("disconnect")
        assertThat(world.sessions.values.map { it.stops }).containsExactly(1, 1)
        // A row after the close starts nothing
        world.show("c")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
    }

    @Test
    fun `an app whose renderer dies comes back at once, and a second death before it starts backs off`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.hold = CompletableDeferred()
        world.slots.die(0, SpiralGoneReason.Crashed)
        runCurrent()
        // At once, no settle
        assertThat(world.slots.mounts).hasSize(2)
        world.slots.die(0, SpiralGoneReason.Killed)
        world.slots.hold = null
        runCurrent()
        // The system took its page twice before it started: a moment may cure that
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.Temporary)
        advanceTimeBy(1_900)
        assertThat(world.slots.mounts).hasSize(2)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(3)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        // A start that worked ends the failure
        assertThat(world.state("a").failure).isNull()
        world.close()
    }

    @Test
    fun `a post that wedges twice stays a card until the next foreground`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.die(0, SpiralGoneReason.Hung)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        world.slots.die(0, SpiralGoneReason.Wedged)
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        world.registry.setForeground(false)
        world.registry.setForeground(true)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(3)
        world.close()
    }

    @Test
    fun `when posts' process dies every post is its card until it is live again`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        world.show("b", top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.processDied()
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        assertThat(world.rows.getValue("a").cleared).isEqualTo(1)
        assertThat(world.registry.openSlots).isEqualTo(0)
        advanceTimeBy(5_000)
        assertThat(world.slots.mounts).hasSize(2)
        world.slots.state.value = SpiralPostsRelay.State.Live
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(4)
        assertThat(world.state("b").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a failed download is not asked for on the watchdog's beat`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.unavailable += "sha-a"
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        advanceTimeBy(1_500)
        assertThat(world.artifacts.asked).isEqualTo(1)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(world.artifacts.asked).isEqualTo(2)
        assertThat(world.slots.open).isEmpty()
        world.close()
    }

    @Test
    fun `a post for a newer runtime asks for an update and is never tried again`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.outcomes += SpiralMountOutcome.NeedsNewerApp
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        advanceTimeBy(120_000)
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(world.state("a").needsNewerApp).isTrue()
        world.close()
    }

    @Test
    fun `every refusal of the SDK's mount verdict shows the card that couldn't start it, and nothing mounts`() = runTest {
        for (reason in SpiralMountRefusal.entries) {
            val world = SpiralPostWorld(this)
            world.verdict = { _, _ -> SpiralMountVerdict.Refused(reason) }
            world.show("a")
            advanceTimeBy(SETTLED)
            runCurrent()
            assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
            assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
            // Not tried again on the watchdog's beat: a refusal is the verdict's, until the app comes back
            advanceTimeBy(120_000)
            assertThat(world.slots.mounts).isEmpty()
            assertThat(world.verdictsAsked).hasSize(1)
            world.close()
        }
    }

    @Test
    fun `an artifact refused or too large is final, not fetched again on every back-off, until Retry or the foreground`() = runTest {
        for (outcome in listOf(SpiralArtifactOutcome.Refused, SpiralArtifactOutcome.TooLarge(3_000_000))) {
            val world = SpiralPostWorld(this)
            world.artifacts.final["sha-a"] = outcome
            world.show("a")
            advanceTimeBy(SETTLED)
            runCurrent()
            assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
            assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
            // Past every back-off while in sight: the same bytes would give the same answer, so they aren't downloaded again
            advanceTimeBy(120_000)
            runCurrent()
            assertThat(world.artifacts.asked).isEqualTo(1)
            assertThat(world.slots.mounts).isEmpty()
            // The reader's Retry asks again, once, and the store forgets its answer for it
            world.registry.retry(world.id("a"))
            assertThat(world.artifacts.forgotten).containsExactly("sha-a")
            // The server still refuses it: the store's answer is final again
            world.artifacts.final["sha-a"] = outcome
            runCurrent()
            assertThat(world.artifacts.asked).isEqualTo(2)
            advanceTimeBy(120_000)
            runCurrent()
            assertThat(world.artifacts.asked).isEqualTo(2)
            // Back in the foreground: asked once more
            world.registry.setForeground(false)
            world.registry.setForeground(true)
            advanceTimeBy(SETTLED)
            runCurrent()
            assertThat(world.artifacts.forgotten).containsExactly("sha-a", "sha-a")
            assertThat(world.artifacts.asked).isEqualTo(3)
            world.close()
        }
    }

    @Test
    fun `a published post whose file the server no longer has says its file is gone, final until the foreground (D10)`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.final["sha-a"] = SpiralArtifactOutcome.NotFound
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FileGone)
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        // No back-off brings it back: not fetched again in sight
        advanceTimeBy(120_000)
        runCurrent()
        assertThat(world.artifacts.asked).isEqualTo(1)
        assertThat(world.slots.mounts).isEmpty()
        // Back in the foreground it is asked once more (the store forgets its answer), and still gone says so again
        world.registry.setForeground(false)
        world.registry.setForeground(true)
        assertThat(world.artifacts.forgotten).containsExactly("sha-a")
        world.artifacts.final["sha-a"] = SpiralArtifactOutcome.NotFound
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.artifacts.asked).isEqualTo(2)
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FileGone)
        world.close()
    }

    @Test
    fun `a manifest the SDK says is for a newer runtime asks for an update, as the posts' process would, and never mounts`() = runTest {
        val world = SpiralPostWorld(this)
        world.verdict = { _, _ -> SpiralMountVerdict.NeedsNewerApp }
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        advanceTimeBy(120_000)
        assertThat(world.state("a").needsNewerApp).isTrue()
        assertThat(world.state("a").failure).isNull()
        assertThat(world.slots.mounts).isEmpty()
        world.close()
    }

    @Test
    fun `a post whose runtime the SDK doesn't play is never started, nor its artifact fetched`() = runTest {
        val world = SpiralPostWorld(this)
        world.playsRuntime = { it != "9" }
        world.show("a", runtime = "9")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.artifacts.asked).isEqualTo(0)
        assertThat(world.slots.mounts).isEmpty()
        world.close()
    }

    @Test
    fun `a failure of the SDK's runtime answer or mount verdict is never a mount`() = runTest {
        val unanswered = SpiralPostWorld(this)
        unanswered.playsRuntime = { error("panicked") }
        unanswered.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(unanswered.artifacts.asked).isEqualTo(0)
        assertThat(unanswered.slots.mounts).isEmpty()
        unanswered.close()

        val world = SpiralPostWorld(this)
        world.verdict = { _, _ -> error("panicked") }
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        assertThat(world.slots.mounts).isEmpty()
        world.close()
    }

    @Test
    fun `whether a post's runtime plays is asked of the SDK once, not on every scroll beat`() = runTest {
        val world = SpiralPostWorld(this)
        val asked = mutableListOf<String>()
        world.playsRuntime = {
            asked += it
            it != "9"
        }
        // Its row moves on every beat, as a scroll moves it; each move asks whether it may run
        repeat(20) { beat ->
            world.show("a", top = 100 + beat, runtime = "9")
            advanceTimeBy(500)
        }
        runCurrent()
        assertThat(asked).containsExactly("9")
        world.close()
    }

    @Test
    fun `the app mounts on the verdict's runtime with the verdict's grant, never the manifest's own`() = runTest {
        val world = SpiralPostWorld(this)
        val granted = mapOf("time.read" to SpiralAppCapability.TimeRead)
        // The event names none and the manifest `1`: what the frame is told is the SDK's answer alone (a blank one is `1` there, W9 `mount`)
        world.verdict = { runtime, manifest ->
            assertThat(runtime).isEqualTo("")
            assertThat(manifest.runtime).isEqualTo("1")
            aMount(granted, runtime = "1.2")
        }
        world.show("a", runtime = "")
        advanceTimeBy(SETTLED)
        runCurrent()
        val binding = world.slots.bindings.values.single()
        assertThat(binding.runtime).isEqualTo("1.2")
        assertThat(binding.instance.granted).isEqualTo(granted)
        world.close()
    }

    @Test
    fun `an interrupted start is tried twice more while it is seen, then backs off`() = runTest {
        val world = SpiralPostWorld(this)
        repeat(4) { world.slots.outcomes += SpiralMountOutcome.Lost }
        world.show("a")
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(3)
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.Temporary)
        world.close()
    }

    @Test
    fun `a row handed a new post drops the old post's app from it`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.show("b", rowName = "a")
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b").inOrder()
        assertThat(world.state("b").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `an evicted post keeps the picture taken at the list's rest, and a failure drops it`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        val a = world.show("a")
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("a").picture).isEqualTo("picture of a")
        world.registry.moved(world.id("a"), a, seen = 0.0, top = -2_000)
        world.show("b")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        assertThat(world.state("a").picture).isEqualTo("picture of a")
        // A failure says the post isn't there: its picture goes
        world.artifacts.unavailable += "sha-a"
        world.registry.moved(world.id("a"), a, seen = 1.0, top = 100)
        world.registry.moved(world.id("b"), world.rows.getValue("b"), seen = 0.0, top = 2_000)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("a").picture).isNull()
        world.close()
    }

    @Test
    fun `a timeline whose slots another timeline holds waits on its card, then starts when one frees`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.budget = 1
        world.show("a")
        world.show("b", top = 900)
        advanceTimeBy(SETTLED + 2_000)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a")
        assertThat(world.state("b").phase).isEqualTo(Phase.Waiting)
        assertThat(world.state("b").failure).isNull()
        // A tap couldn't take another timeline's slot: no «Tap to open» here
        assertThat(world.state("b").waitsForTap).isFalse()
        world.slots.budget = 2
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SETTLED)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "b")
        world.close()
    }

    @Test
    fun `a session that can't start is a failure with its back-off, not a start on every beat`() = runTest {
        val world = SpiralPostWorld(this)
        world.sessionsFail = true
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        // Its state couldn't be read: a moment may cure that
        assertThat(world.state("a").failure).isEqualTo(SpiralPostFailure.Temporary)
        advanceTimeBy(1_500)
        assertThat(world.sessions.size).isEqualTo(1)
        assertThat(world.slots.open).isEmpty()
        world.close()
    }

    @Test
    fun `a start cut short by a sheet over the room leaves the card, not the spinner`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.holdEvery = CompletableDeferred()
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Loading)
        world.registry.setCovered(true)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        world.close()
    }

    @Test
    fun `a start that finds its row gone leaves the card, not the spinner`() = runTest {
        val world = SpiralPostWorld(this)
        world.artifacts.holdEvery = CompletableDeferred()
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        // Out of sight while it fetched: the start ends at its next check
        world.registry.moved(world.id("a"), row, seen = 0.0, top = -2_000)
        world.artifacts.holdEvery?.complete(Unit)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.open).isEmpty()
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        world.close()
    }

    @Test
    fun `a running post follows the row into dark mode`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.calls.clear()
        row.isDark = true
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.slots.calls).contains("open 0 dark")
        world.close()
    }

    @Test
    fun `a running post's slot is opened again with its row's new ground`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.calls.clear()
        // The ground alone: `:posts` paints it under the page, which draws no background of its own
        row.ground = 0xFF2C2C2E.toInt()
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.slots.calls).contains("open 0 ground ff2c2c2e")
        world.close()
    }

    @Test
    fun `a row that changes size and ground in one move opens its slot again with the new ground`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.calls.clear()
        // A rotation into the other theme: the row's next layout reports both at once
        row.width = 800
        row.ground = 0xFF2C2C2E.toInt()
        world.registry.moved(world.id("a"), row, 1.0, 100)
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS)
        runCurrent()
        assertThat(world.slots.calls).contains("open 0 ground ff2c2c2e")
        world.close()
    }

    @Test
    fun `a session whose start is cut short is given back`() = runTest {
        val world = SpiralPostWorld(this)
        world.sessionsHold = CompletableDeferred()
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.sessions.getValue("a").starts).isEqualTo(1)
        world.registry.detach(world.id("a"), row)
        runCurrent()
        assertThat(world.sessions.getValue("a").stops).isEqualTo(1)
        world.close()
    }

    @Test
    fun `a post may not run where the phone can't play posts`() = runTest {
        val world = SpiralPostWorld(this)
        world.phone.value = SpiralPostFallback.PhoneCannotPlay
        world.show("a")
        advanceTimeBy(5_000)
        assertThat(world.slots.mounts).isEmpty()
        world.close()
    }

    @Test
    fun `a kept app back in a row lifts its cover only once its page drew there`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        val drawn = CompletableDeferred<Unit>()
        world.slots.revealHold = drawn
        world.show("a", rowName = "a2")
        runCurrent()
        assertThat(world.slots.calls.last()).isEqualTo("reveal 0")
        // The page hasn't drawn here yet: the row keeps its picture or card
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        advanceTimeBy(1_000)
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        assertThat(world.slots.calls.count { it == "reveal 0" }).isEqualTo(1)
        drawn.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.slots.mounts).hasSize(1)
        world.close()
    }

    @Test
    fun `a kept app silent on its return is replaced and counts as a wedge`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        world.slots.revealOutcomes += SpiralRevealOutcome.Silent
        world.show("a", rowName = "a2")
        runCurrent()
        // Destroyed, never parked, then started again
        assertThat(world.slots.calls).contains("close 0")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        // Silent a second time: the post stays a card until the next foreground
        world.registry.detach(world.id("a"), world.rows.getValue("a2"))
        runCurrent()
        world.slots.revealOutcomes += SpiralRevealOutcome.Silent
        world.show("a", rowName = "a3")
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("a").phase).isEqualTo(Phase.Waiting)
        world.close()
    }

    @Test
    fun `the watchdog sleeps while the timeline is away`() = runTest {
        val world = SpiralPostWorld(this)
        assertThat(world.registry.watchBeats).isEqualTo(0)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        // In sight: a beat every half second
        var beats = world.registry.watchBeats
        advanceTimeBy(5_000)
        assertThat(world.registry.watchBeats - beats).isAtLeast(9)
        // In the background, a minute costs no wake-up at all (it used to be 120)
        world.registry.setForeground(false)
        runCurrent()
        beats = world.registry.watchBeats
        advanceTimeBy(60_000)
        assertThat(world.registry.watchBeats).isEqualTo(beats)
        world.registry.setForeground(true)
        runCurrent()
        advanceTimeBy(5_000)
        assertThat(world.registry.watchBeats - beats).isAtLeast(9)
        // Covered by a sheet or the media viewer: the same
        world.registry.setCovered(true)
        runCurrent()
        beats = world.registry.watchBeats
        advanceTimeBy(60_000)
        assertThat(world.registry.watchBeats).isEqualTo(beats)
        world.close()
    }

    @Test
    fun `a kept app whose reveal finds no mount is started again, and a death meanwhile counts as one`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        world.slots.revealOutcomes += SpiralRevealOutcome.NotMounted
        world.show("a", rowName = "a2")
        runCurrent()
        // Out of its slot, its card while it waits
        assertThat(world.slots.calls).contains("unmount 0")
        assertThat(world.state("a").phase).isNotEqualTo(Phase.Ready)
        // The renderer had died: the death decides, and a death is started again at once, without the settle
        world.slots.die(0, SpiralGoneReason.Crashed)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a reveal answered for a row the post already left changes nothing`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        val answer = CompletableDeferred<Unit>()
        world.slots.revealHold = answer
        // Asked for a2, which says silent; the post moves to a3 before the answer comes
        world.slots.revealOutcomes += SpiralRevealOutcome.Silent
        val a2 = world.show("a", rowName = "a2")
        runCurrent()
        world.registry.detach(world.id("a"), a2)
        world.show("a", rowName = "a3")
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertThat(world.slots.calls).doesNotContain("close 0")
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a page that says nothing while its row is out of sight is not counted as a wedge`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        val answer = CompletableDeferred<Unit>()
        world.slots.revealHold = answer
        world.slots.revealOutcomes += SpiralRevealOutcome.Silent
        world.slots.revealOutcomes += SpiralRevealOutcome.Silent
        val a2 = world.show("a", rowName = "a2")
        runCurrent()
        // Scrolled out of sight before the page answered: paused, so silent
        world.registry.moved(world.id("a"), a2, seen = 0.0, top = 3_000)
        advanceTimeBy(SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        answer.complete(Unit)
        runCurrent()
        assertThat(world.slots.calls).doesNotContain("close 0")
        // Seen again: asked again; silent now while seen is a wedge
        world.registry.moved(world.id("a"), a2, seen = 1.0, top = 100)
        runCurrent()
        assertThat(world.slots.calls.count { it == "reveal 0" }).isEqualTo(2)
        assertThat(world.slots.calls).contains("close 0")
        world.close()
    }

    @Test
    fun `a post handed another row during its mount lifts its cover there only once it drew there`() = runTest {
        val world = SpiralPostWorld(this)
        val started = CompletableDeferred<Unit>()
        world.slots.hold = started
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(1)
        // The list gives the post another row while its app starts in the first row's window
        world.show("a", rowName = "a2")
        runCurrent()
        assertThat(world.rows.getValue("a2").shown).isNotNull()
        val drawn = CompletableDeferred<Unit>()
        world.slots.revealHold = drawn
        started.complete(Unit)
        runCurrent()
        // It painted in the old window: the new row keeps its cover until the page drew in it
        assertThat(world.slots.calls.last()).isEqualTo("reveal 0")
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        drawn.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        assertThat(world.slots.mounts).hasSize(1)
        world.close()
    }

    @Test
    fun `a post whose row is opened again in a new window during its mount lifts its cover only once it drew there`() = runTest {
        val world = SpiralPostWorld(this)
        val started = CompletableDeferred<Unit>()
        world.slots.hold = started
        val row = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        // The row turned dark while the app started: its slot is opened again in the row's new window
        row.isDark = true
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 100)
        runCurrent()
        assertThat(world.slots.calls).contains("open 0 dark")
        val drawn = CompletableDeferred<Unit>()
        world.slots.revealHold = drawn
        started.complete(Unit)
        runCurrent()
        assertThat(world.slots.calls.last()).isEqualTo("reveal 0")
        assertThat(world.state("a").phase).isEqualTo(Phase.Away)
        drawn.complete(Unit)
        runCurrent()
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a row that leaves sight and comes back while its reveal waits is asked again, not counted as a wedge`() = runTest {
        val world = SpiralPostWorld(this)
        val first = world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("a"), first)
        runCurrent()
        val answer = CompletableDeferred<Unit>()
        world.slots.revealHold = answer
        // The first ask would say silent: its page was paused for part of the wait
        world.slots.revealOutcomes += SpiralRevealOutcome.Silent
        val a2 = world.show("a", rowName = "a2")
        runCurrent()
        assertThat(world.slots.calls.count { it == "reveal 0" }).isEqualTo(1)
        world.registry.moved(world.id("a"), a2, seen = 0.0, top = 3_000)
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS)
        runCurrent()
        assertThat(world.slots.calls.last()).isEqualTo("visible 0 false")
        // Back in sight before the answer came
        world.registry.moved(world.id("a"), a2, seen = 1.0, top = 100)
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertThat(world.slots.calls).doesNotContain("close 0")
        assertThat(world.slots.calls.count { it == "reveal 0" }).isEqualTo(2)
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(world.state("a").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a waiting post whose tap would make no room stops saying tap to open, though another post is armed`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 1)
        world.show("a", seen = 0.7)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.show("b", seen = 0.5, top = 900)
        world.show("c", seen = 0.6, top = 1_500)
        advanceTimeBy(SETTLED + 1_000)
        runCurrent()
        assertThat(world.state("b").waitsForTap).isTrue()
        assertThat(world.state("c").waitsForTap).isTrue()
        // The reader taps c: it takes a's slot and keeps it while it is seen, so no tap on b could make room now
        world.registry.tapToOpen(world.id("c"))
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "c").inOrder()
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SETTLED)
        runCurrent()
        assertThat(world.state("a").waitsForTap).isFalse()
        assertThat(world.state("b").waitsForTap).isFalse()
        world.close()
    }

    @Test
    fun `back in the foreground the posts on screen read again at once, the others later`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        val bRow = world.show("b", top = 900)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.detach(world.id("b"), bRow)
        runCurrent()
        val aReads = world.sessions.getValue("a").staleReads
        val bReads = world.sessions.getValue("b").staleReads
        world.registry.setForeground(false)
        runCurrent()
        world.registry.setForeground(true)
        runCurrent()
        assertThat(world.sessions.getValue("a").staleReads).isEqualTo(aReads + 1)
        assertThat(world.sessions.getValue("b").staleReads).isEqualTo(bReads)
        world.close()
    }

    @Test
    fun `a surface no row takes is let go of at once`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.discarded).isEmpty()
        val stray = world.slots.strayPackage(0)
        runCurrent()
        assertThat(world.slots.discarded).containsExactly(stray)
        world.close()
    }

    @Test
    fun `posts no row shows keep at most 8 sessions`() = runTest {
        val world = SpiralPostWorld(this, maxLive = 2)
        repeat(20) { index ->
            val name = "p$index"
            val row = world.show(name, top = 100)
            advanceTimeBy(SETTLED)
            runCurrent()
            world.registry.detach(world.id(name), row)
            runCurrent()
        }
        assertThat(world.sessions).hasSize(20)
        // Two still hold a slot, one may wait for the next trim; the rest beyond 8 gave their readers back
        assertThat(world.sessions.values.count { it.stops == 0 }).isAtMost(8 + 2 + 1)
        world.close()
    }

    @Test
    fun `a post is mounted under its title, for the shell to name its page by`() = runTest {
        val world = SpiralPostWorld(this)
        val row = FakeSpiralPostRow("a", world.slots.calls)
        world.registry.attach(world.post("a").copy(title = "Pizza night"), row)
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 100)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).containsExactly(0 to "a")
        assertThat(world.slots.bindings.getValue(0).title).isEqualTo("Pizza night")
        world.close()
    }

    @Test
    fun `an edit of a running post's title alone mounts it again under the new title`() = runTest {
        val world = SpiralPostWorld(this)
        val row = FakeSpiralPostRow("a", world.slots.calls)
        world.registry.attach(world.post("a").copy(title = "Pizza night"), row)
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 100)
        advanceTimeBy(SETTLED)
        runCurrent()
        // The same artifact, a new title: the page was named at mount
        val state = world.registry.attach(world.post("a").copy(title = "Pizza Friday"), row)
        world.registry.moved(world.id("a"), row, seen = 1.0, top = 100)
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SETTLED)
        runCurrent()
        assertThat(world.slots.mounts.map { it.second }).containsExactly("a", "a")
        assertThat(world.slots.bindings.values.last().title).isEqualTo("Pizza Friday")
        assertThat(state.value.phase).isEqualTo(Phase.Ready)
        // Attached again unchanged: nothing mounts again
        world.registry.attach(world.post("a").copy(title = "Pizza Friday"), row)
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        world.close()
    }

    private companion object {
        const val SETTLED = SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10
    }
}
