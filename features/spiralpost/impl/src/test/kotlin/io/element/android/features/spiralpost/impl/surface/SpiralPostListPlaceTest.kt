/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralpost.api.LocalSpiralPostListPlace
import io.element.android.features.spiralpost.api.MutableSpiralPostListPlace
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.impl.registry.SpiralPostWorld
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostNotices
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A timeline's row knows where its list shows (the room's chat background measures it), so its field can tell the keyboard's room. */
class SpiralPostListPlaceTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun TestScope.idle() = repeat(3) {
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    @Test
    fun `a timeline's row reads the list place it is composed under, and none outside a list`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = DefaultSpiralPostTimeline(
            registry = world.registry,
            context = ApplicationProvider.getApplicationContext(),
            foreground = FakeAppForegroundStateService(),
            room = FakeBaseRoom(),
            viewers = DefaultSpiralPostViewers(),
            notices = DefaultSpiralPostNotices(),
            rules = FakeSpiralPostArtifacts(),
            kept = SpiralPostKeptViewer(backgroundScope),
        )
        val ref = { name: String -> world.post(name).let { SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), "Lunch") } }
        val place = MutableSpiralPostListPlace().apply {
            top = 231
            bottom = 870
        }
        rule.setContent {
            ElementTheme {
                CompositionLocalProvider(LocalSpiralPostListPlace provides place) {
                    timeline.Post(ref("a"), Modifier.size(200.dp, 150.dp), onLongClick = null) {}
                }
                timeline.Post(ref("b"), Modifier.size(200.dp, 150.dp), onLongClick = null) {}
            }
        }
        idle()
        val rows = rule.activity.window.decorView.rows()
        assertThat(rows.map { it.listPlace }).containsExactly(place, null)
        timeline.close()
        world.close()
    }

    private fun View.rows(): List<SpiralPostRowView> = when (this) {
        is SpiralPostRowView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).rows() }
        else -> emptyList()
    }
}
