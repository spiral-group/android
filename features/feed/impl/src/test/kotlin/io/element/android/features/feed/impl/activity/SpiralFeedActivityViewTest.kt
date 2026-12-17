/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

class SpiralFeedActivityViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `nothing yet, with From Spiral above it, draws its empty state and the way to the notices`() = with(rule) {
        val opened = mutableListOf<FeedTarget>()
        setContent {
            SpiralFeedActivityView(
                state = aFeedActivityState(content = FeedActivityContent.Shown(isEmpty = true), entries = emptyList()),
                onBack = {},
                onOpen = { opened += it },
                fixedNow = PREVIEW_NOW,
            )
        }
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_activity_empty_title)).assertExists()
        onNodeWithTag(TestTags.spiralFeedActivityNotices.value).performClick()
        assertThat(opened).containsExactly(FeedTarget.Notices)
        Unit
    }

    @Test
    fun `a row opens its post`() = with(rule) {
        val opened = mutableListOf<FeedTarget>()
        setContent { SpiralFeedActivityView(state = aFeedActivityState(), onBack = {}, onOpen = { opened += it }, fixedNow = PREVIEW_NOW) }
        onAllNodesWithTag(TestTags.spiralFeedActivityEntry.value).onFirst().performClick()
        assertThat(opened).containsExactly(FeedTarget.Post("post-1"))
        Unit
    }

    @Test
    fun `while the first page is read, rows of the final size, and From Spiral above them`() = with(rule) {
        setContent {
            SpiralFeedActivityView(
                state = aFeedActivityState(content = FeedActivityContent.Loading, entries = emptyList()),
                onBack = {},
                onOpen = {},
                fixedNow = PREVIEW_NOW,
            )
        }
        onNodeWithTag(TestTags.spiralFeedActivityPlaceholders.value).assertExists()
        onNodeWithTag(TestTags.spiralFeedActivityNotices.value).assertIsDisplayed()
        Unit
    }

    @Test
    fun `From Spiral read after the list lands on the screen's top, not above it`() = with(rule) {
        var state by mutableStateOf(aFeedActivityState(notices = null))
        setContent { SpiralFeedActivityView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW) }
        waitForIdle()
        state = aFeedActivityState(notices = FeedActivityNoticesRow(unread = 1))
        waitForIdle()
        onNodeWithTag(TestTags.spiralFeedActivityNotices.value).assertIsDisplayed()
        Unit
    }

    @Test
    fun `a comment's row opens its post at the comment`() = with(rule) {
        val opened = mutableListOf<FeedTarget>()
        setContent { SpiralFeedActivityView(state = aFeedActivityState(), onBack = {}, onOpen = { opened += it }, fixedNow = PREVIEW_NOW) }
        onAllNodesWithTag(TestTags.spiralFeedActivityEntry.value)[1].performClick()
        assertThat(opened).containsExactly(FeedTarget.Post("post-1", commentId = "2"))
        Unit
    }
}
