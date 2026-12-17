/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.test.aFeedNotice
import io.element.android.libraries.feed.test.aNoticeStatement
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test

/** W12 § 6.8: the statement is the legal one (DSA Art. 17), so each of its lines is drawn, in its own words, and none is merged. */
class SpiralFeedNoticesViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `every line of a statement is drawn on its own, the reasons behind Why, and View post opens the post`() = with(rule) {
        val notice = aFeedNotice(
            id = "n1",
            kind = FeedNoticeKind.Removed,
            statement = aNoticeStatement(isAutomated = true).copy(
                trigger = FeedNoticeTrigger.Reports,
                isDetectedByAutomatedMeans = true,
                ruleTitle = "Harassment",
                ruleExplanation = "Don't target a person with abuse.",
                moderatorComment = "Repeated insults.",
                legalGround = "Terms § 4.2",
                appealContact = "appeals@spiral.md",
            ),
        )
        val opened = mutableListOf<FeedTarget>()
        setContent {
            SpiralFeedNoticesView(
                state = aFeedNoticesState(notices = listOf(notice)).copy(notices = persistentListOf(notice)),
                onBack = {},
                onOpen = { opened += it },
                fixedNow = PREVIEW_NOW,
            )
        }
        val words = activity.resources
        onNodeWithText(words.getString(SpiralStrings.screen_feed_notice_removed_post_title)).assertExists()
        // Closed, the reasons aren't there yet
        assertThat(onAllNodesWithText(words.getString(SpiralStrings.screen_feed_notice_trigger_reports)).fetchSemanticsNodes()).isEmpty()
        onNodeWithText(words.getString(SpiralStrings.screen_feed_notice_why)).performClick()
        listOf(
            words.getString(SpiralStrings.screen_feed_notice_trigger_reports),
            words.getString(SpiralStrings.screen_feed_notice_automated_detected),
            words.getString(SpiralStrings.screen_feed_notice_decided_automatically),
            words.getString(SpiralStrings.screen_feed_notice_rule, "Harassment"),
            "Don't target a person with abuse.",
            words.getString(SpiralStrings.screen_feed_notice_moderator_comment),
            "Repeated insults.",
            words.getString(SpiralStrings.screen_feed_notice_legal_ground, "Terms § 4.2"),
        ).forEach { line ->
            // Each its own text: a line merged into another wouldn't be found whole
            assertThat(onAllNodesWithText(line).fetchSemanticsNodes()).hasSize(1)
        }
        onNodeWithText(words.getString(SpiralStrings.screen_feed_notice_appeal, "appeals@spiral.md")).assertExists()
        onNodeWithText(words.getString(SpiralStrings.screen_feed_notice_view_post)).performScrollTo().performClick()
        assertThat(opened).containsExactly(FeedTarget.Post(notice.postId!!))
        Unit
    }

    @Test
    fun `without the post's page there is no View post`() = with(rule) {
        setContent {
            SpiralFeedNoticesView(
                state = aFeedNoticesState(notices = listOf(aFeedNotice())).copy(pages = FeedPages.BUILT.copy(post = false)),
                onBack = {},
                onOpen = {},
                fixedNow = PREVIEW_NOW,
            )
        }
        assertThat(onAllNodesWithText(activity.resources.getString(SpiralStrings.screen_feed_notice_view_post)).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    @Test
    fun `while the first page is read, rows of a notice's size`() = with(rule) {
        setContent {
            SpiralFeedNoticesView(state = aFeedNoticesState(content = FeedNoticesContent.Loading, notices = emptyList()), onBack = {}, onOpen = {})
        }
        onNodeWithTag(TestTags.spiralFeedNoticesPlaceholders.value).assertExists()
        Unit
    }
}
