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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralpost.api.LocalSpiralPostSelecting
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.impl.registry.SpiralPostRegistry
import io.element.android.features.spiralpost.impl.registry.SpiralPostWorld
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostNotices
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What a screen reader may explore of a post's row (TalkBack inside a live post): the post's own nodes once it shows ready, and none under
 * its cover or while the timeline selects messages, when the reader's finger selects the row.
 */
class SpiralPostExplorableTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun TestScope.idle() = repeat(3) {
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    @Test
    fun `a ready post is explored, one under its cover or in a selecting timeline isn't`() {
        assertThat(isExplorable(isReady = true, isSelecting = false)).isTrue()
        assertThat(isExplorable(isReady = false, isSelecting = false)).isFalse()
        assertThat(isExplorable(isReady = true, isSelecting = true)).isFalse()
        assertThat(isExplorable(isReady = false, isSelecting = true)).isFalse()
    }

    /** A row's own post can't be shown ready here (a SurfaceView has no host token without a real window): the row under its cover. */
    @Test
    fun `a timeline's row is no stop of its post while the post starts, selecting or not`() = runTest {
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
        val post = world.post("a").let { SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), "Lunch") }
        var isSelecting by mutableStateOf(false)
        rule.setContent {
            ElementTheme {
                CompositionLocalProvider(LocalSpiralPostSelecting provides isSelecting) {
                    timeline.Post(post, Modifier.size(200.dp, 150.dp), onLongClick = null) {}
                }
            }
        }
        idle()
        val row = rule.activity.window.decorView.rows().single()
        assertThat(row.isExplorable).isFalse()
        assertThat(row.postSurface.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        isSelecting = true
        idle()
        assertThat(row.isExplorable).isFalse()
        timeline.close()
        world.close()
    }

    private fun View.rows(): List<SpiralPostRowView> = when (this) {
        is SpiralPostRowView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).rows() }
        else -> emptyList()
    }
}
