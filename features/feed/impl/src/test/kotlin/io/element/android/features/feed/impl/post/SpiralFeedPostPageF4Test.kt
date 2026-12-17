/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.latest.performCustomAction
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.test.aFeedComment
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test

/** The post page's parts that F4 brings: the comment an activity row is about, «All notices», Report on a comment. */
class SpiralFeedPostPageF4Test : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the post opens at the comment an activity row is about, once`() = with(rule) {
        val comments = (1..30).map { aFeedComment(id = "c$it", text = "Comment number $it") }
        val events = mutableListOf<FeedPostEvent>()
        setContent {
            SpiralFeedPostPageView(
                state = aFeedPostPageState(items = commentItems(comments, hasField = true).toImmutableList(), focusedCommentId = "c27")
                    .copy(eventSink = { events += it }),
                onBack = {},
                onOpen = {},
                fixedNow = PREVIEW_NOW,
            )
        }
        waitForIdle()
        // A comment's row is one node for TalkBack, its words its description
        onNode(hasContentDescription("Comment number 27", substring = true)).assertIsDisplayed()
        assertThat(events).containsExactly(FeedPostEvent.FocusedCommentShown)
        Unit
    }

    @Test
    fun `a held post's banner offers All notices, only where their page is built`() = with(rule) {
        val opened = mutableListOf<FeedTarget>()
        val held = FeedPostBanner(FeedPostBanner.Kind.Held, FeedStatement.Found(null))
        setContent {
            SpiralFeedPostPageView(state = aFeedPostPageState(banner = held), onBack = {}, onOpen = { opened += it }, fixedNow = PREVIEW_NOW)
        }
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_notices_open)).performClick()
        assertThat(opened).containsExactly(FeedTarget.Notices)
        Unit
    }

    @Test
    fun `without the notices' page, no All notices`() = with(rule) {
        val held = FeedPostBanner(FeedPostBanner.Kind.Held, FeedStatement.Found(null))
        setContent {
            SpiralFeedPostPageView(
                state = aFeedPostPageState(banner = held).copy(pages = FeedPages.BUILT.copy(notices = false)),
                onBack = {},
                onOpen = {},
                fixedNow = PREVIEW_NOW,
            )
        }
        assertThat(onAllNodes(hasText(activity.getString(SpiralStrings.screen_feed_notices_open))).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    @Test
    fun `Report is offered on someone else's visible comment, never on one's own or a held one`() = with(rule) {
        val opened = mutableListOf<FeedTarget>()
        setContent { CommentsPage(pages = FeedPages.BUILT, onOpen = { opened += it }) }
        val report = activity.getString(SpiralStrings.screen_feed_report_comment_title)
        assertThat(onAllNodes(hasCustomAction(report)).fetchSemanticsNodes()).hasSize(1)
        onNode(hasCustomAction(report)).performCustomAction(report)
        assertThat(opened).containsExactly(FeedTarget.Report(FeedReportSubject.Comment("c1")))
        Unit
    }

    @Test
    fun `without the report's page, no comment offers Report`() = with(rule) {
        setContent { CommentsPage(pages = FeedPages.BUILT.copy(report = false), onOpen = {}) }
        val report = activity.getString(SpiralStrings.screen_feed_report_comment_title)
        assertThat(onAllNodes(hasCustomAction(report)).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    @Composable
    private fun CommentsPage(pages: FeedPages, onOpen: (FeedTarget) -> Unit) {
        val others = aFeedComment(id = "c1", text = "Someone else's")
        val own = aFeedComment(id = "c2", text = "Mine").copy(isAuthor = true, canDelete = true)
        val held = aFeedComment(id = "c3", text = "Under review", state = FeedCommentState.Held).copy(isAuthor = true)
        SpiralFeedPostPageView(
            state = aFeedPostPageState(items = commentItems(listOf(others, own, held), hasField = true).toImmutableList()).copy(pages = pages),
            onBack = {},
            onOpen = onOpen,
            fixedNow = PREVIEW_NOW,
        )
    }

    private fun hasCustomAction(label: String) = SemanticsMatcher("has the custom action $label") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == label }
    }

    @Test
    fun `a comment is reportable when it is someone else's, visible, and the report's page is built`() {
        val others = aFeedComment(id = "c1")
        assertThat(others.isReportable(FeedPages.BUILT)).isTrue()
        assertThat(others.copy(isAuthor = true).isReportable(FeedPages.BUILT)).isFalse()
        assertThat(others.copy(state = FeedCommentState.Held).isReportable(FeedPages.BUILT)).isFalse()
        assertThat(others.copy(state = FeedCommentState.Other("newer")).isReportable(FeedPages.BUILT)).isFalse()
        assertThat(others.isReportable(FeedPages.BUILT.copy(report = false))).isFalse()
    }
}
