/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A draft's live preview in its thread's registry (I6 § 2.5 item 1, § 2.9; iOS `DraftPreview`). */
class SpiralPostPreviewRegistryTest {
    @Test
    fun `a draft's preview plays its own code in a preview session, as the instance «preview»`() = runTest {
        val world = SpiralPostWorld(this)
        val (_, preview) = world.showPreview("draft")
        advanceTimeBy(SETTLED)
        runCurrent()
        // The code was opened on the phone already: nothing is fetched, and no room post's session is made for it
        assertThat(world.artifacts.asked).isEqualTo(0)
        assertThat(world.sessions).isEmpty()
        assertThat(world.previewsMade).containsExactly(preview)
        assertThat(world.slots.mounts).containsExactly(0 to "preview")
        assertThat(world.slots.bindings.getValue(0).artifact).isSameInstanceAs(preview.artifact)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a draft's preview is mounted under the draft's title`() = runTest {
        val world = SpiralPostWorld(this)
        val (row, preview) = world.showPreview("draft")
        // The draft's title, as its row hands it over (the row's own source, titled)
        world.registry.attach(SpiralPostSource(world.id("draft"), "sha-draft", preview, "1", title = "Team lunch poll"), row)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).containsExactly(0 to "preview")
        assertThat(world.slots.bindings.getValue(0).title).isEqualTo("Team lunch poll")
        world.close()
    }

    @Test
    fun `a draft's preview that fails to start is tried twice more, then says it couldn't start, and nothing restarts it by itself`() = runTest {
        val world = SpiralPostWorld(this)
        world.previewsFail = true
        world.showPreview("draft")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1)
        // The first two failures are the preview's own restarts: the card says nothing of them
        assertThat(world.state("draft").failure).isNull()
        // Its back-offs pass, and the watchdog arms it again each time
        advanceTimeBy(LONG_WHILE)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1 + SpiralPostRegistry.PREVIEW_RETRIES)
        // Its starts ran out: «Couldn't start this post», with Retry (iOS `DraftPreview.offersRetry`)
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Waiting)
        // Nothing starts it again by itself, not the app coming back, which keeps its Retry
        world.previewsFail = false
        world.registry.setForeground(false)
        world.registry.setForeground(true)
        advanceTimeBy(LONG_WHILE)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1 + SpiralPostRegistry.PREVIEW_RETRIES)
        assertThat(world.slots.mounts).isEmpty()
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.close()
    }

    @Test
    fun `Retry starts a draft's preview once, however often it is tapped, and a failed one offers Retry again`() = runTest {
        val world = SpiralPostWorld(this)
        world.previewsFail = true
        world.showPreview("draft")
        advanceTimeBy(SETTLED + LONG_WHILE)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1 + SpiralPostRegistry.PREVIEW_RETRIES)
        // Two taps: one start; meanwhile the card says nothing of the failures before it
        world.registry.retry(world.id("draft"))
        world.registry.retry(world.id("draft"))
        assertThat(world.state("draft").failure).isNull()
        runCurrent()
        assertThat(world.previewsMade).hasSize(2 + SpiralPostRegistry.PREVIEW_RETRIES)
        // It failed too: Retry again, and no start of its own
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        advanceTimeBy(LONG_WHILE)
        runCurrent()
        assertThat(world.previewsMade).hasSize(2 + SpiralPostRegistry.PREVIEW_RETRIES)
        // The next works: the preview plays
        world.previewsFail = false
        world.registry.retry(world.id("draft"))
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.previewsMade).hasSize(3 + SpiralPostRegistry.PREVIEW_RETRIES)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("draft").failure).isNull()
        world.close()
    }

    @Test
    fun `a start that works gives a draft's preview its restarts back`() = runTest {
        val world = SpiralPostWorld(this)
        // Two failed mounts, then one that paints
        world.slots.outcomes += listOf(SpiralMountOutcome.Failed, SpiralMountOutcome.Failed)
        world.showPreview("draft")
        advanceTimeBy(SETTLED + LONG_WHILE)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(3)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        // Stopped by the app going away, it fails twice more on its return: still its own two restarts, then it plays
        world.registry.setForeground(false)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.outcomes += listOf(SpiralMountOutcome.Failed, SpiralMountOutcome.Failed)
        world.registry.setForeground(true)
        advanceTimeBy(SETTLED + LONG_WHILE)
        runCurrent()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        assertThat(world.state("draft").failure).isNull()
        world.close()
    }

    @Test
    fun `posts failing for a moment put no Retry on a draft whose starts haven't run out`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.state.value = SpiralPostsRelay.State.NotLive("the posts service couldn't be bound", isWebViewRefused = false, isTransient = true)
        world.showPreview("draft")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").failure).isNull()
        world.slots.state.value = SpiralPostsRelay.State.Live
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a draft whose host wedges twice in a row says it couldn't start, offers Retry, and nothing restarts it by itself`() = runTest {
        val world = SpiralPostWorld(this)
        world.showPreview("draft")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        // Once: started again at once; held, that start hasn't worked yet
        world.slots.hold = CompletableDeferred()
        world.slots.die(world.slots.mounts.last().first, SpiralGoneReason.Wedged)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        // Twice in a row: its starts ran out
        world.slots.hold = null
        world.slots.die(world.slots.mounts.last().first, SpiralGoneReason.Wedged)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        // Not the app coming back: only Retry starts it
        world.registry.setForeground(false)
        advanceTimeBy(SETTLED)
        runCurrent()
        world.registry.setForeground(true)
        advanceTimeBy(LONG_WHILE)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.registry.retry(world.id("draft"))
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(3)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a start that works forgives a draft's preview its wedge`() = runTest {
        val world = SpiralPostWorld(this)
        world.showPreview("draft")
        advanceTimeBy(SETTLED)
        runCurrent()
        world.slots.die(world.slots.mounts.last().first, SpiralGoneReason.Wedged)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        // Started again and working: a later wedge is its first, so it starts again by itself
        world.slots.die(world.slots.mounts.last().first, SpiralGoneReason.Wedged)
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").failure).isNull()
        assertThat(world.slots.mounts).hasSize(3)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `Retry on a draft while posts fail for a moment starts it once posts are live`() = runTest {
        val world = SpiralPostWorld(this)
        world.previewsFail = true
        world.showPreview("draft")
        advanceTimeBy(SETTLED + LONG_WHILE)
        runCurrent()
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.previewsFail = false
        world.slots.state.value = SpiralPostsRelay.State.NotLive("proxy: IllegalStateException", isWebViewRefused = false, isTransient = true)
        runCurrent()
        world.registry.retry(world.id("draft"))
        assertThat(world.slots.calls).contains("retry")
        // Nothing is on its way yet: the face keeps saying it couldn't start, and another tap does nothing more
        runCurrent()
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        world.registry.retry(world.id("draft"))
        runCurrent()
        assertThat(world.slots.calls.count { it == "retry" }).isEqualTo(1)
        world.slots.state.value = SpiralPostsRelay.State.Live
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        assertThat(world.previewsMade).hasSize(2 + SpiralPostRegistry.PREVIEW_RETRIES)
        world.close()
    }

    @Test
    fun `a draft the runtime refuses says it couldn't start at once, and each Retry asks once more`() = runTest {
        val world = SpiralPostWorld(this)
        world.slots.outcomes += SpiralMountOutcome.Refused
        world.showPreview("draft")
        advanceTimeBy(SETTLED + LONG_WHILE)
        runCurrent()
        // The same bytes would be refused again: no restarts of its own
        assertThat(world.slots.mounts).hasSize(1)
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        // A Retry refused too offers Retry again, and waits
        world.slots.outcomes += SpiralMountOutcome.Refused
        world.registry.retry(world.id("draft"))
        advanceTimeBy(SETTLED + LONG_WHILE)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(2)
        assertThat(world.state("draft").failure).isEqualTo(SpiralPostFailure.FailedToStart)
        // The next one plays
        world.registry.retry(world.id("draft"))
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).hasSize(3)
        assertThat(world.state("draft").phase).isEqualTo(Phase.Ready)
        world.close()
    }

    @Test
    fun `a draft never takes a slot the room under its thread holds`() = runTest {
        val world = SpiralPostWorld(this)
        // Every slot of the phone is the room's
        world.slots.budget = 0
        world.showPreview("draft")
        advanceTimeBy(SETTLED + 2_000)
        runCurrent()
        assertThat(world.slots.calls.filter { it.startsWith("open") || it.startsWith("close") }).isEmpty()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Waiting)
        assertThat(world.state("draft").waitsForTap).isFalse()
        // The room covered gives its slots back: the draft starts then
        world.slots.budget = 1
        advanceTimeBy(SpiralPostRegistry.WATCH_EVERY_MILLIS + SETTLED)
        runCurrent()
        assertThat(world.slots.mounts).containsExactly(0 to "preview")
        world.close()
    }

    private companion object {
        const val SETTLED = SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10

        // Past every back-off the registry would wait
        const val LONG_WHILE = 30L * 60 * 1000
    }
}
