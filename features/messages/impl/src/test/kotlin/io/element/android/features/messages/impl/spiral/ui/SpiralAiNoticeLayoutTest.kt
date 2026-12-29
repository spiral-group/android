/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import android.app.Application
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider.getApplicationContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.ui.preview.SpiralTimelineAiNoticePreview
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Where the line stands: at the start of the time's line when both fit, above the time when they don't. */
class SpiralAiNoticeLayoutTest : RobolectricTest() {
    @Test
    fun `both fit, one line under the text, the notice at the start and the time at the end`() = runAndroidComposeUiTest<ComponentActivity> {
        show(max = 300.dp, text = 280.dp, notice = 150.dp)
        val (text, notice, time) = bounds()
        assertThat(notice.left).isEqualTo(text.left)
        assertThat(notice.top).isAtLeast(text.bottom)
        assertThat(time.right).isEqualTo(text.right)
        assertThat(time.center.y).isEqualTo(notice.center.y)
    }

    @Test
    fun `a short reply's bubble grows to hold both`() = runAndroidComposeUiTest<ComponentActivity> {
        show(max = 300.dp, text = 40.dp, notice = 150.dp)
        val (_, notice, time) = bounds()
        assertThat(time.left).isAtLeast(notice.right)
        assertThat(time.center.y).isEqualTo(notice.center.y)
    }

    @Test
    fun `they don't fit, the notice stands above the time and nothing overlaps`() = runAndroidComposeUiTest<ComponentActivity> {
        show(max = 200.dp, text = 190.dp, notice = 170.dp)
        val (text, notice, time) = bounds()
        assertThat(notice.top).isAtLeast(text.bottom)
        assertThat(time.top).isAtLeast(notice.bottom)
    }

    @Test
    fun `right to left mirrors the line, and a left to right text keeps its side`() = runAndroidComposeUiTest<ComponentActivity> {
        show(max = 300.dp, text = 40.dp, notice = 150.dp, direction = LayoutDirection.Rtl)
        val (text, notice, time) = bounds()
        assertThat(notice.left).isAtLeast(time.right)
        assertThat(text.left).isEqualTo(time.left)
    }

    @Test
    fun `a right to left text keeps to its own side over the screen's line`() = runAndroidComposeUiTest<ComponentActivity> {
        show(max = 300.dp, text = 40.dp, notice = 150.dp, textDirection = LayoutDirection.Rtl)
        val (text, notice, time) = bounds()
        assertThat(text.right).isEqualTo(time.right)
        assertThat(notice.left).isLessThan(text.left)
    }

    @Test
    fun `a screen reader says the line with its reply, before the time`() = runAndroidComposeUiTest<ComponentActivity> {
        shadowOf(getApplicationContext<Application>().getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        setSafeContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
            ) { SpiralTimelineAiNoticePreview() }
        }
        val notice = activity!!.getString(SpiralStrings.screen_room_timeline_ai_notice)
        // The merged rows: the three replies the server marked, and no other. The words themselves are a View, which a UI test leaves out
        val rows = onAllNodes(hasText(notice)).fetchSemanticsNodes()
        assertThat(rows).hasSize(3)
        rows.forEach { row ->
            assertThat(row.config[SemanticsProperties.ContentDescription].first()).contains("Olena")
            assertThat(row.config[SemanticsProperties.Text].map { it.text }).containsAtLeast(notice, "9:34").inOrder()
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(
        max: Dp,
        text: Dp,
        notice: Dp,
        direction: LayoutDirection = LayoutDirection.Ltr,
        textDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        setSafeContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.width(max)) {
                    SpiralAiNoticeLayout(
                        contentDirection = textDirection,
                        notice = { Box(Modifier.size(notice, 16.dp).testTag("notice")) },
                        time = { Box(Modifier.size(40.dp, 20.dp).testTag("time")) },
                    ) { Box(Modifier.size(text, 40.dp).testTag("text")) }
                }
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.bounds(): List<Rect> =
        listOf("text", "notice", "time").map { onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
}
