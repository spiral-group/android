/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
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
    fun `a draft's preview that fails to start is tried twice more, then stays its card with no Retry`() = runTest {
        val world = SpiralPostWorld(this)
        world.previewsFail = true
        world.showPreview("draft")
        advanceTimeBy(SETTLED)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1)
        // Its back-offs pass, and the watchdog arms it again each time
        advanceTimeBy(LONG_WHILE)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1 + SpiralPostRegistry.PREVIEW_RETRIES)
        assertThat(world.state("draft").failure).isNull()
        assertThat(world.state("draft").phase).isEqualTo(Phase.Waiting)
        // Nothing starts it again: not a Retry, not the app coming back
        world.previewsFail = false
        world.registry.retry(world.id("draft"))
        world.registry.setForeground(false)
        world.registry.setForeground(true)
        advanceTimeBy(LONG_WHILE)
        runCurrent()
        assertThat(world.previewsMade).hasSize(1 + SpiralPostRegistry.PREVIEW_RETRIES)
        assertThat(world.slots.mounts).isEmpty()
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
