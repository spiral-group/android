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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.BubbleInk
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideBubbleInk
import io.element.android.compound.theme.Theme
import io.element.android.features.spiralpost.api.SpiralPostRef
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
import org.robolectric.Shadows.shadowOf

/**
 * What a post's row and its viewer tell `:posts` to paint under the page, which draws no background: the theme's ground, also on an own
 * bubble, whose ink darkens the blue. Never transparent, which would show the surface's black.
 */
class SpiralPostGroundTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `in light a post's row and its viewer send the theme's ground, not an own bubble's ink`() = groundsIn(Theme.Light)

    @Test
    fun `in dark a post's row and its viewer send the theme's ground, not an own bubble's ink`() = groundsIn(Theme.Dark)

    private fun groundsIn(theme: Theme) = runTest {
        run {
            val world = SpiralPostWorld(this)
            world.show("a")
            advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
            runCurrent()
            val timeline = DefaultSpiralPostTimeline(
                registry = world.registry,
                context = ApplicationProvider.getApplicationContext(),
                foreground = FakeAppForegroundStateService(),
                room = FakeBaseRoom(userDisplayNameResult = { Result.success("Alice") }, userAvatarUrlResult = { Result.success(null) }),
                viewers = DefaultSpiralPostViewers(),
                notices = DefaultSpiralPostNotices(),
                rules = FakeSpiralPostArtifacts(),
                kept = SpiralPostKeptViewer(backgroundScope),
            )
            // The post as the world shows it, its title too: a new title would mount the running app again
            val post = world.post("a").let { SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), it.title) }
            var themeGround = 0
            var inkGround = 0
            rule.setContent {
                ElementTheme(theme = theme, applySystemBarsUpdate = false) {
                    themeGround = ElementTheme.colors.bgSubtleSecondary.toArgb()
                    ProvideBubbleInk(BubbleInk.Solid) {
                        inkGround = ElementTheme.colors.bgSubtleSecondary.toArgb()
                        Column {
                            timeline.Post(post, Modifier.size(200.dp, 150.dp), onLongClick = null) {}
                            timeline.Viewer(over = {})
                        }
                    }
                }
            }
            timeline.expand(post)
            repeat(3) {
                runCurrent()
                shadowOf(Looper.getMainLooper()).idle()
                rule.waitForIdle()
            }
            val rows = rule.activity.window.decorView.rows()
            assertThat(inkGround).isNotEqualTo(themeGround)
            assertThat(rows.map { it.isViewer }).containsExactly(false, true)
            for (row in rows) assertThat(row.ground).isEqualTo(themeGround)
            timeline.close()
            world.close()
        }
    }

    private fun View.rows(): List<SpiralPostRowView> = when (this) {
        is SpiralPostRowView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).rows() }
        else -> emptyList()
    }
}
