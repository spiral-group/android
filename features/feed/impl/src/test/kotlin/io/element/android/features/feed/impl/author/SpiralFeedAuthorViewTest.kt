/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.paragraphDirectionsOf
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** W12 § 6.9: a person is reported from their page's menu, as they are blocked: never oneself or Spiral's account. */
class SpiralFeedAuthorViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the menu reports the person where the report's page is built`() = with(rule) {
        val opened = mutableListOf<FeedTarget>()
        setContent { SpiralFeedAuthorView(state = aFeedAuthorState(), onBack = {}, onOpen = { opened += it }, fixedNow = PREVIEW_NOW) }
        onNodeWithContentDescription(activity.getString(CommonStrings.a11y_user_menu)).performClick()
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_report_author_title)).performClick()
        assertThat(opened).containsExactly(FeedTarget.Report(FeedReportSubject.Author("@ann:spiral.md")))
        Unit
    }

    @Test
    fun `no Report without its page`() = with(rule) {
        val state = aFeedAuthorState().copy(pages = FeedPages.BUILT.copy(author = false, report = false))
        setContent { SpiralFeedAuthorView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW) }
        onNodeWithContentDescription(activity.getString(CommonStrings.a11y_user_menu)).performClick()
        assertThat(onAllNodes(hasText(activity.getString(SpiralStrings.screen_feed_report_author_title))).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    /** An author without a name is headed by the ID, in the header and in the top bar: left to right on an RTL screen. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a nameless author's ID heads the page left to right on a right-to-left screen`() = with(rule) {
        val state = aFeedAuthorState(header = aNamelessHeader())
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SpiralFeedAuthorView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW)
            }
        }
        // The header's name line and the ID line under it
        assertThat(paragraphDirectionsOf("@ann:spiral.md")).containsExactly(ResolvedTextDirection.Ltr, ResolvedTextDirection.Ltr).inOrder()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a nameless author's ID in the top bar runs left to right on a right-to-left screen`() = with(rule) {
        val state = aFeedAuthorState(header = aNamelessHeader())
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SpiralFeedAuthorView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW)
            }
        }
        onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        val results = mutableListOf<TextLayoutResult>()
        onNode(hasText("@ann:spiral.md") and isHeading(), useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        assertThat(results.single().getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Ltr)
    }

    private fun aNamelessHeader() = FeedAuthorHeader(
        userId = "@ann:spiral.md",
        name = null,
        avatarUrl = null,
        bio = null,
        isOfficial = false,
        isNameWithheld = false,
    )
}
