/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.timeline.components.event.aGalleryItem
import io.element.android.features.messages.impl.timeline.components.event.aTimelineItemGalleryContent
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** W3 § 8.1: the album's last tile, and one TalkBack element with an action per picture. */
class SpiralAlbumViewTest : RobolectricTest() {
    @Test
    fun `seven pictures show five tiles, the last +3, and one action per tile that opens its picture`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<Int>()
        val content = aTimelineItemGalleryContent(caption = "The view", items = List(7) { aGalleryItem(width = 1200, height = 800) })
        setContent {
            ElementTheme {
                SpiralAlbumView(eventId = null, content = content, onGalleryItemClick = { opened.add(it) }, onLongClick = null)
            }
        }
        onAllNodesWithText("+3", useUnmergedTree = true).assertCountEquals(1)
        val album = onNodeWithContentDescription("The view").fetchSemanticsNode()
        val actions = album.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertThat(actions).hasSize(5)
        actions.forEach { it.action() }
        assertThat(opened).containsExactly(0, 1, 2, 3, 4).inOrder()
        assertThat(album.config.getOrNull(SemanticsProperties.ContentDescription)).containsExactly("The view")
    }

    @Test
    fun `five pictures need no count`() = runAndroidComposeUiTest<ComponentActivity> {
        val content = aTimelineItemGalleryContent(items = List(5) { aGalleryItem() })
        setContent {
            ElementTheme {
                SpiralAlbumView(eventId = null, content = content, onGalleryItemClick = {}, onLongClick = null)
            }
        }
        onAllNodesWithText("+", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }
}
