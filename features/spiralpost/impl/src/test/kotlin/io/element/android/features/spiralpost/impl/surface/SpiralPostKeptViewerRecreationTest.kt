/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The viewer open as the process went, through the activity's own saved state (a recreation round trip): taken back in a process started
 * again by the person's own launch, in the room it was in, never over a room a notification or a link opened, and never over the screen's
 * own saved state.
 */
class SpiralPostKeptViewerRecreationTest : RobolectricTest() {
    private val me = SessionId("@me:spiral.test")
    private val post = EventId("\$post")
    private val roomA = RoomId("!a:spiral.test")
    private val roomB = RoomId("!b:spiral.test")

    @Test
    fun `a process the person starts again reopens the viewer in its own room, once`() = runTest {
        restored(launcher(), isNewProcess = true) { activity, kept ->
            assertThat(kept.restoredFor(activity, me, roomB, saved = null)).isNull()
        }
        restored(launcher(), isNewProcess = true) { activity, kept ->
            assertThat(kept.restoredFor(activity, me, roomA, saved = null)).isEqualTo(post.value)
            assertThat(kept.restoredFor(activity, me, roomA, saved = null)).isNull()
        }
    }

    @Test
    fun `the screen's own saved state comes first, and the activity's then goes`() = runTest {
        restored(launcher(), isNewProcess = true) { activity, kept ->
            assertThat(kept.restoredFor(activity, me, roomA, saved = "\$own")).isEqualTo("\$own")
            assertThat(kept.restoredFor(activity, me, roomA, saved = null)).isNull()
        }
    }

    @Test
    fun `a process a notification starts again opens the room on its message, with no viewer over it`() = runTest {
        val notification = Intent(ApplicationProvider.getApplicationContext(), ComponentActivity::class.java).setAction(Intent.ACTION_VIEW)
        restored(notification, isNewProcess = true) { activity, kept ->
            assertThat(kept.restoredFor(activity, me, roomA, saved = null)).isNull()
        }
    }

    @Test
    fun `the same process made anew leaves it to the screen's own saved state`() = runTest {
        restored(launcher(), isNewProcess = false) { activity, kept ->
            assertThat(kept.restoredFor(activity, me, roomA, saved = null)).isNull()
        }
    }

    private fun launcher() = Intent(ApplicationProvider.getApplicationContext(), ComponentActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)

    /** [post]'s viewer open in [roomA] as the activity went; the activity made anew from what it saved, the app's state new too. */
    private fun TestScope.restored(intent: Intent, isNewProcess: Boolean, check: (ComponentActivity, SpiralPostKeptViewer) -> Unit) {
        ActivityScenario.launch<ComponentActivity>(intent).use { scenario ->
            val timeline = Any()
            val before = SpiralPostKeptViewer(backgroundScope)
            scenario.onActivity {
                before.attach(it)
                before.report(timeline, me, roomA, post)
            }
            scenario.recreate()
            val after = SpiralPostKeptViewer(backgroundScope).apply {
                processAgeMillis = { if (isNewProcess) 1_000L else SpiralPostKeptViewer.RESTORED_MILLIS * 10 }
            }
            scenario.onActivity { check(it, after) }
            // Held until the activity saved: the kept viewer holds the screen that reported it weakly
            assertThat(timeline).isNotNull()
        }
    }
}
