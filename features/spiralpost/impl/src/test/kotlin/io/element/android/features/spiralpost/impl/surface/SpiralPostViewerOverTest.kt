/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.impl.registry.SpiralPostRegistry
import io.element.android.features.spiralpost.impl.registry.SpiralPostWorld
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostNotices
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** The timeline's viewer and what the screen draws over it (the room's line about refused moves): one keyboard reach, one line. */
class SpiralPostViewerOverTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `with a post open, Tab reaches the line over the viewer, and the line is the same one before, during and after`() = runTest {
        val world = SpiralPostWorld(this)
        world.show("a")
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        runCurrent()
        val timeline = DefaultSpiralPostTimeline(
            registry = world.registry,
            context = rule.activity,
            foreground = FakeAppForegroundStateService(),
            room = FakeBaseRoom(userDisplayNameResult = { Result.success("Alice") }, userAvatarUrlResult = { Result.success(null) }),
            viewers = DefaultSpiralPostViewers(),
            notices = DefaultSpiralPostNotices(),
            rules = FakeSpiralPostArtifacts(),
            kept = SpiralPostKeptViewer(backgroundScope),
        )
        var made = 0
        rule.setContent {
            timeline.Viewer(over = {
                val line = remember { ++made }
                Box(Modifier.size(48.dp).testTag("review $line").clickable {})
            })
        }
        rule.waitForIdle()
        val post = world.post("a").let { SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), "Lunch") }
        rule.runOnUiThread { timeline.expand(post) }
        rule.waitForIdle()
        assertThat(timeline.openPost.value).isNotNull()
        fun tab() = rule.runOnIdle {
            val window = rule.activity.window.decorView
            window.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB))
            window.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_TAB))
        }
        // ✕ first, then the line
        tab()
        rule.onNode(hasContentDescription(rule.activity.getString(CommonStrings.action_close)) and hasClickAction()).assertIsFocused()
        tab()
        rule.onNodeWithTag("review 1").assertIsFocused()
        rule.runOnUiThread { timeline.closeViewer() }
        rule.waitForIdle()
        rule.onNodeWithTag("review 1").assertExists()
        assertThat(made).isEqualTo(1)
        timeline.close()
    }
}
