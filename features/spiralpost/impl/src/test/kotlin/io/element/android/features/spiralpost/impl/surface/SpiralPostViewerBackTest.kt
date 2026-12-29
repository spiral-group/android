/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.impl.registry.SpiralPostRegistry
import io.element.android.features.spiralpost.impl.registry.SpiralPostWorld
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostNotices
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** W9 § 4.8: Back closes the post open full screen from the moment it opens, before its viewer has drawn, and is the room's otherwise. */
class SpiralPostViewerBackTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `back in the frame between opening a post and its viewer drawing closes the viewer, never the room`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        runCurrent()
        val timeline = DefaultSpiralPostTimeline(
            registry = world.registry,
            context = rule.activity,
            foreground = FakeAppForegroundStateService(),
            room = FakeBaseRoom(),
            viewers = DefaultSpiralPostViewers(),
            notices = DefaultSpiralPostNotices(),
            rules = FakeSpiralPostArtifacts(),
            kept = SpiralPostKeptViewer(backgroundScope),
        )
        // The screen's node started: the timeline is on show
        timeline.setCovered(false)
        var roomUps = 0
        rule.setContent {
            // The room's own Back, under the viewer
            BackHandler { roomUps++ }
            timeline.Viewer(over = {})
        }
        rule.waitForIdle()
        // Away and back: every Back bound to the screen's life is registered again on its start, the viewer's too, above the room's
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        val post = world.post("a").let { SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), "Lunch") }
        rule.runOnUiThread {
            timeline.expand(post)
            // No frame in between: the viewer hasn't composed yet
            rule.activity.onBackPressedDispatcher.onBackPressed()
        }
        assertThat(roomUps).isEqualTo(0)
        assertThat(timeline.openPost.value).isNull()
        assertThat(world.registry.expanded.value).isNull()
        rule.waitForIdle()
        // No viewer open: Back is the room's
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertThat(roomUps).isEqualTo(1)
        timeline.close()
    }

    @Test
    fun `back with the keyboard over the post in the viewer closes the keyboard only, the next the viewer, above a later room's back`() = runTest {
        val world = SpiralPostWorld(this)
        val row = world.show("a")
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        runCurrent()
        val timeline = DefaultSpiralPostTimeline(
            registry = world.registry,
            context = rule.activity,
            foreground = FakeAppForegroundStateService(),
            room = FakeBaseRoom(),
            viewers = DefaultSpiralPostViewers(),
            notices = DefaultSpiralPostNotices(),
            rules = FakeSpiralPostArtifacts(),
            kept = SpiralPostKeptViewer(backgroundScope),
        )
        // The screen's node started: the timeline is on show
        timeline.setCovered(false)
        var roomUps = 0
        var pickerUps = 0
        var isPickerShown by mutableStateOf(false)
        rule.setContent {
            BackHandler { roomUps++ }
            timeline.Viewer(over = {})
            // A Back the room adds after the viewer composed: the composer's emoji picker, left open under the viewer
            if (isPickerShown) BackHandler { pickerUps++ }
        }
        rule.waitForIdle()
        isPickerShown = true
        rule.waitForIdle()
        val post = world.post("a").let { SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), "Lunch") }
        rule.runOnUiThread { timeline.expand(post) }
        rule.waitForIdle()
        // A tap into the post's field, its keyboard let open (the viewer's own surface can't show a post here: no host token)
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            world.registry.touch(world.id("a"), row, aTouch(action))
        }
        world.slots.inputEvents.tryEmit(SpiralPostsRelay.Input.Field(0, SpiralPostField(0, 100, 200, 150)))
        runCurrent()
        row.place()
        runCurrent()
        rule.waitForIdle()
        assertThat(world.registry.holdsKeyboard.value).isTrue()
        assertThat(timeline.openPost.value).isNotNull()
        // Back closes the keyboard only: the viewer stays, with what was typed
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertThat(world.slots.calls.last()).isEqualTo("blur 0")
        assertThat(timeline.openPost.value).isNotNull()
        rule.waitForIdle()
        // The next Back closes the viewer, never the room
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertThat(timeline.openPost.value).isNull()
        assertThat(roomUps).isEqualTo(0)
        assertThat(pickerUps).isEqualTo(0)
        timeline.close()
    }

    private fun aTouch(action: Int) = SpiralPostTouch(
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
}
