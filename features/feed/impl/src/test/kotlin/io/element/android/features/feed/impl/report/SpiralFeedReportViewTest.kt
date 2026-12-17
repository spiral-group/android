/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportReceipt
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.hours

/** W12 § 6.9: the report page's rules that only the view keeps. */
class SpiralFeedReportViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `while it is sent the page can't be left by its back button`() = with(rule) {
        setContent { SpiralFeedReportView(state = aFeedReportState(reason = FeedReportReason.Spam, isSending = true), onClose = {}) }
        onNodeWithContentDescription(activity.getString(CommonStrings.action_back)).assertIsNotEnabled()
        Unit
    }

    @Test
    fun `on the receipt there is Done and no back button`() = with(rule) {
        var closed = 0
        setContent {
            SpiralFeedReportView(
                state = aFeedReportState(receipt = FeedReportReceipt("r1", PREVIEW_NOW + 24.hours, isExisting = false)),
                onClose = { closed++ }
            )
        }
        assertThat(onAllNodes(hasContentDescription(activity.getString(CommonStrings.action_back))).fetchSemanticsNodes()).isEmpty()
        onNodeWithText(activity.getString(CommonStrings.action_done)).performClick()
        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun `what was reported is gone, and OK closes the page`() = with(rule) {
        var closed = 0
        setContent { SpiralFeedReportView(state = aFeedReportState(dialog = FeedReportDialog.NotAvailable), onClose = { closed++ }) }
        onNodeWithText(activity.getString(CommonStrings.action_ok)).performClick()
        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun `a person's report has no footer about holding, a post's has`() = with(rule) {
        setContent { SpiralFeedReportView(state = aFeedReportState(subject = FeedReportSubject.Author("@bob:spiral.md")), onClose = {}) }
        val footer = activity.getString(SpiralStrings.screen_feed_report_severe_footer)
        assertThat(onAllNodes(hasText(footer)).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    @Test
    fun `a post's report says what a severe reason does`() = with(rule) {
        setContent { SpiralFeedReportView(state = aFeedReportState(subject = FeedReportSubject.Post("p1")), onClose = {}) }
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_report_severe_footer)).assertExists()
        Unit
    }

    @Test
    fun `the detail's counter shows from 900 code points`() = with(rule) {
        setContent { SpiralFeedReportView(state = aFeedReportState(reason = FeedReportReason.Spam, detail = "x".repeat(899)), onClose = {}) }
        assertThat(onAllNodes(hasText("899 / 1000")).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    @Test
    fun `the counter at 900`() = with(rule) {
        setContent { SpiralFeedReportView(state = aFeedReportState(reason = FeedReportReason.Spam, detail = "x".repeat(900)), onClose = {}) }
        onNodeWithText("900 / 1000", useUnmergedTree = true).assertExists()
        Unit
    }
}
