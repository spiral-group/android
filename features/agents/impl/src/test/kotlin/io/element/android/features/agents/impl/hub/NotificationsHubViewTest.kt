/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityItem
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.test.AN_AGENTS_INSTANT
import io.element.android.libraries.agents.test.AN_APPROVAL_ID
import io.element.android.libraries.agents.test.aVisitorMessage
import io.element.android.libraries.agents.test.anActivityRow
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationsHubViewTest : RobolectricTest() {
    private val approval = NeedsActionRow.Approval(
        id = AN_APPROVAL_ID,
        agentName = "Ann's assistant",
        preview = "Hi! Ann is away.",
        detail = ApprovalRowDetail.Person("@olena:spiral.md"),
        createdAt = AN_AGENTS_INSTANT,
    )
    private val visitor = VisitorRow(message = aVisitorMessage(), visitorName = "Bob", text = "Hello", agentName = "Ann's assistant")

    private fun aFullState(eventSink: (NotificationsHubEvent) -> Unit = {}) = aNotificationsHubState(
        needsAction = HubNeedsAction.Rows(persistentListOf(approval)),
        visitors = listOf(visitor),
        activity = ActivityListState.Rows(persistentListOf(ActivityItem(anActivityRow(), "Ann's assistant", null)), LoadMore.None),
        eventSink = eventSink,
    )

    @Test
    fun `each section has a heading`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { NotificationsHubView(state = aFullState(), onBackClick = {}) }
        listOf(
            SpiralStrings.screen_notifications_hub_needs_action_section,
            SpiralStrings.screen_notifications_hub_visitors_section,
            SpiralStrings.screen_notifications_hub_activity_section,
        ).forEach { section ->
            val title = activity!!.getString(section)
            onNode(hasScrollToNodeAction()).performScrollToNode(hasText(title))
            onNode(hasText(title) and isHeading()).assertExists()
        }
    }

    @Test
    fun `a card's row reads as one, kind to whom, and opens the card`() = runAndroidComposeUiTest<ComponentActivity> {
        val recorder = EventsRecorder<NotificationsHubEvent>()
        setContent { NotificationsHubView(state = aFullState(recorder), onBackClick = {}) }
        val row = onNodeWithTag(TestTags.spiralHubNeedsActionRow.value)
        val texts = row.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertThat(texts).containsAtLeast(
            activity!!.getString(SpiralStrings.screen_notifications_hub_kind_approval),
            "Ann's assistant",
            "Hi! Ann is away.",
            // The bare MXID: it is laid out left to right, so TalkBack reads no control characters
            "@olena:spiral.md",
        ).inOrder()
        row.assertHasClickAction().performClick()
        recorder.assertList(listOf(NotificationsHubEvent.SelectApproval(AN_APPROVAL_ID)))
    }

    @Test
    fun `a visitor's row opens on a tap and is removed by its screen reader action`() = runAndroidComposeUiTest<ComponentActivity> {
        val recorder = EventsRecorder<NotificationsHubEvent>()
        setContent { NotificationsHubView(state = aFullState(recorder), onBackClick = {}) }
        val node = onAllNodesWithTag(TestTags.spiralHubVisitorRow.value).fetchSemanticsNodes().single()
        val texts = node.config[SemanticsProperties.Text].map { it.text }
        assertThat(texts).containsAtLeast(activity!!.getString(SpiralStrings.screen_notifications_hub_visitor_new_message), "Bob", "Hello").inOrder()
        val dismiss = node.config[SemanticsActions.CustomActions].single()
        assertThat(dismiss.label).isEqualTo(activity!!.getString(SpiralStrings.action_dismiss_visitor_message))
        runOnUiThread { dismiss.action() }
        onNode(hasText("Bob")).performClick()
        recorder.assertList(listOf(NotificationsHubEvent.DismissVisitor(visitor.message), NotificationsHubEvent.SelectVisitor(visitor.message)))
    }

    @Test
    fun `nothing at all says so, and nothing else is drawn`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            NotificationsHubView(
                state = aNotificationsHubState(needsAction = HubNeedsAction.Rows(persistentListOf()), activity = ActivityListState.Empty, isEmpty = true),
                onBackClick = {},
            )
        }
        onNode(hasText(activity!!.getString(SpiralStrings.screen_notifications_hub_empty_title))).assertExists()
        onNode(hasText(activity!!.getString(SpiralStrings.screen_notifications_hub_empty_subtitle))).assertExists()
        // The screen's title only: no section
        onAllNodes(isHeading()).assertCountEquals(1)
        onNode(isHeading() and hasText(activity!!.getString(SpiralStrings.screen_notifications_hub_title))).assertExists()
    }

    @Test
    fun `what waits failed - its error with a reachable Retry, and no placeholders under it`() = runAndroidComposeUiTest<ComponentActivity> {
        val recorder = EventsRecorder<NotificationsHubEvent>()
        setContent { NotificationsHubView(state = aNotificationsHubState(needsAction = HubNeedsAction.Failed, eventSink = recorder), onBackClick = {}) }
        onNode(hasText(activity!!.getString(SpiralStrings.screen_notifications_hub_needs_action_load_failure))).assertExists()
        onAllNodesWithContentDescription(activity!!.getString(CommonStrings.common_loading)).assertCountEquals(0)
        onNode(hasText(activity!!.getString(CommonStrings.action_retry))).assertHasClickAction().performClick()
        recorder.assertList(listOf(NotificationsHubEvent.Retry))
    }

    @Test
    fun `the activity failed - its own error and Retry`() = runAndroidComposeUiTest<ComponentActivity> {
        val recorder = EventsRecorder<NotificationsHubEvent>()
        setContent {
            NotificationsHubView(
                state = aNotificationsHubState(
                    needsAction = HubNeedsAction.Rows(persistentListOf()),
                    activity = ActivityListState.Failed,
                    eventSink = recorder
                ),
                onBackClick = {},
            )
        }
        onNode(hasText(activity!!.getString(SpiralStrings.screen_notifications_hub_load_failed))).assertExists()
        onNode(hasText(activity!!.getString(CommonStrings.action_retry))).performClick()
        recorder.assertList(listOf(NotificationsHubEvent.Retry))
    }

    @Test
    fun `while it is read, one Loading for a screen reader`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { NotificationsHubView(state = aNotificationsHubState(), onBackClick = {}) }
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_loading)).assertExists()
    }

    /** An approval's preview that is only an ID (as a name falls back to) is laid out left to right; a message keeps its direction. */
    @Test
    fun `an approval preview that is an ID is laid out left to right on a right-to-left screen`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = persistentListOf(
            approval.copy(preview = "@carol:spiral.md"),
            approval.copy(id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000c"), preview = "سلام، آنا نیست"),
        )
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                NotificationsHubView(state = aNotificationsHubState(needsAction = HubNeedsAction.Rows(rows)), onBackClick = {})
            }
        }
        assertThat(paragraphDirectionOf("@carol:spiral.md")).isEqualTo(ResolvedTextDirection.Ltr)
        assertThat(paragraphDirectionOf("سلام، آنا نیست")).isEqualTo(ResolvedTextDirection.Rtl)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.paragraphDirectionOf(text: String): ResolvedTextDirection {
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single().getParagraphDirection(0)
    }

    /** A verification row's two lines are a user ID and a device ID: laid out left to right on an RTL screen, never by a pattern. */
    @Test
    fun `a verification row's IDs are laid out left to right on a right-to-left screen`() = runAndroidComposeUiTest<ComponentActivity> {
        val verification = NeedsActionRow.Verification(
            id = VerificationId.of("01933f2a-7c2e-7b44-9a51-00000000000b"),
            requesterId = "@bob:spiral.md",
            deviceId = "QWERTYUIOP",
            createdAt = AN_AGENTS_INSTANT,
        )
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                NotificationsHubView(state = aNotificationsHubState(needsAction = HubNeedsAction.Rows(persistentListOf(verification))), onBackClick = {})
            }
        }
        listOf("@bob:spiral.md", "QWERTYUIOP").forEach { line ->
            val results = mutableListOf<TextLayoutResult>()
            onNodeWithText(line, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            assertThat(results.single().getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Ltr)
        }
    }
}
