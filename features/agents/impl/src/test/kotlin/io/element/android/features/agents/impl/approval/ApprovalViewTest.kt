/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

@OptIn(ExperimentalTestApi::class)
class ApprovalViewTest : RobolectricTest() {
    @Test
    fun `a closed block request's top is the Blocked banner's height whatever it shows, so nothing moves when the blocks answer`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var card by mutableStateOf(aBlockRequest(state = CardState.Approved, blocksNow = true))
            setContent { ApprovalView(state = anApprovalState(load = loaded(card), canDecide = false), onBackClick = {}) }
            fun topHeight() = onNodeWithTag(TestTags.spiralApprovalBlockTop.value, useUnmergedTree = true).fetchSemanticsNode().size.height
            val blocked = topHeight()
            val others = listOf(
                aBlockRequest(state = CardState.Approved, isReadingBlocks = true),
                aBlockRequest(state = CardState.Approved, blocksNow = false),
                aBlockRequest(state = CardState.Expired, isReadingBlocks = true),
                aBlockRequest(state = CardState.Expired, blocksNow = false),
                aBlockRequest(state = CardState.Rejected, blocksNow = false),
            ).map {
                card = it
                waitForIdle()
                topHeight()
            }
            assertThat(blocked).isGreaterThan(0)
            assertThat(others).containsExactly(blocked, blocked, blocked, blocked, blocked)
        }

    @Test
    fun `the card's controls are its decision and Back, nothing else, so no Report as AD42 says`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = anApprovalState(), onBackClick = {}) }
        val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)
                ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
        }
        assertThat(controls).containsExactly(
            activity!!.getString(CommonStrings.action_back),
            TestTags.spiralApprovalEdit.value,
            TestTags.spiralApprovalReject.value,
            TestTags.spiralApprovalApprove.value,
        )
    }

    @Test
    fun `the person's MXID is read as written, and drawn left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = anApprovalState(), onBackClick = {}) }
        onNodeWithContentDescription("@stranger:example.org").assertExists()
        // Left to right in any language, breaking only after «:» and «.»
        onAllNodesWithText("\u2066@stranger:\u200Bexample.\u200Borg\u2069").assertCountEquals(1)
    }

    @Test
    fun `Reject and Approve send their events, and wait while it can't be decided`() = runAndroidComposeUiTest<ComponentActivity> {
        val recorder = EventsRecorder<ApprovalEvent>()
        setContent { ApprovalView(state = anApprovalState(eventSink = recorder), onBackClick = {}) }
        onNodeWithTag(TestTags.spiralApprovalReject.value).performClick()
        onNodeWithTag(TestTags.spiralApprovalApprove.value).performClick()
        recorder.assertList(listOf(ApprovalEvent.Reject, ApprovalEvent.Approve))
    }

    @Test
    fun `nothing to tap while the card can't be decided`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = anApprovalState(canDecide = false), onBackClick = {}) }
        onNodeWithTag(TestTags.spiralApprovalReject.value).assertIsNotEnabled()
        onNodeWithTag(TestTags.spiralApprovalApprove.value).assertIsNotEnabled()
        onAllNodesWithTag(TestTags.spiralApprovalEdit.value).assertCountEquals(0)
    }

    @Test
    fun `a decided card has no bar and no Edit`() = runAndroidComposeUiTest<ComponentActivity> {
        val decided = anApprovalState(canDecide = false).let { state ->
            val loaded = state.load as ApprovalLoad.Loaded
            state.copy(load = loaded.copy(card = loaded.card.copy(approval = loaded.card.approval.copy(state = CardState.Rejected))))
        }
        setContent { ApprovalView(state = decided, onBackClick = {}) }
        onAllNodesWithTag(TestTags.spiralApprovalReject.value).assertCountEquals(0)
        onAllNodesWithTag(TestTags.spiralApprovalApprove.value).assertCountEquals(0)
        onAllNodesWithTag(TestTags.spiralApprovalEdit.value).assertCountEquals(0)
    }

    @Test
    fun `too narrow for both, Approve on top, and still read after Reject`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = anApprovalState(), onBackClick = {}, modifier = Modifier.width(200.dp)) }
        val reject = onNodeWithTag(TestTags.spiralApprovalReject.value).assertIsEnabled().fetchSemanticsNode()
        val approve = onNodeWithTag(TestTags.spiralApprovalApprove.value).assertIsEnabled().fetchSemanticsNode()
        assertThat(approve.boundsInRoot.top).isLessThan(reject.boundsInRoot.top)
        assertThat(reject.traversalIndex()).isLessThan(approve.traversalIndex())
    }

    @Test
    fun `wide enough, Reject at the start, Approve at the end`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = anApprovalState(), onBackClick = {}) }
        val reject = onNodeWithTag(TestTags.spiralApprovalReject.value).fetchSemanticsNode()
        val approve = onNodeWithTag(TestTags.spiralApprovalApprove.value).fetchSemanticsNode()
        assertThat(reject.boundsInRoot.top).isEqualTo(approve.boundsInRoot.top)
        assertThat(reject.boundsInRoot.left).isLessThan(approve.boundsInRoot.left)
        // The card is read before the bar
        val draft = onAllNodesWithText("Hi! Ann is away", substring = true).fetchSemanticsNodes().first()
        assertThat(draft.boundsInRoot.top).isLessThan(reject.boundsInRoot.top)
    }

    @Test
    fun `a closed card whose message wasn't sent says so first, under a draft heading`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = aClosedState(CardState.Approved, ApprovalMessageDelivery.NotSent), onBackClick = {}) }
        onAllNodesWithText("You approved this, but the message wasn't sent.").assertCountEquals(1)
        onAllNodesWithText("Draft message").assertCountEquals(1)
        onAllNodesWithText("Message sent").assertCountEquals(0)
        onAllNodesWithText("5 minutes ago").assertCountEquals(1)
    }

    @Test
    fun `a closed card whose message went out is headed Message sent`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = aClosedState(CardState.Edited("New words"), ApprovalMessageDelivery.Sent), onBackClick = {}) }
        onAllNodesWithText("You approved it with your edits.").assertCountEquals(1)
        onAllNodesWithText("Message sent").assertCountEquals(1)
        onAllNodesWithText("New words").assertCountEquals(1)
    }

    @Test
    fun `a closed card still sending says the plain outcome, and claims nothing of its message`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = aClosedState(CardState.Approved, ApprovalMessageDelivery.Sending), onBackClick = {}) }
        onAllNodesWithText("You approved this.").assertCountEquals(1)
        onAllNodesWithText("Draft message").assertCountEquals(1)
        onAllNodesWithText("This request is already closed").assertCountEquals(0)
    }

    @Test
    fun `a closed card no longer says what approving would do`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(anApprovalState())
        setContent { ApprovalView(state = state, onBackClick = {}) }
        onAllNodesWithText(EXPLAINER).assertCountEquals(1)
        state = aClosedState(CardState.Rejected, null)
        onAllNodesWithText(EXPLAINER).assertCountEquals(0)
    }

    @Test
    fun `that its message went out is said when it changes on screen, and the ticking time never is`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ApprovalView(state = aClosedState(CardState.Approved, ApprovalMessageDelivery.Sent), onBackClick = {}) }
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        onNode(live and hasText("Message sent"), useUnmergedTree = true).assertExists()
        // The closed row, with its time, is no live region: its close is announced once, by the presenter's word
        for (text in listOf("You approved this.", "5 minutes ago")) {
            onAllNodes(live and (hasText(text) or hasAnyDescendant(hasText(text))), useUnmergedTree = true).assertCountEquals(0)
        }
    }

    private fun aClosedState(state: CardState, delivery: ApprovalMessageDelivery?) = anApprovalState(canDecide = false).let { shown ->
        val loaded = shown.load as ApprovalLoad.Loaded
        val approval = loaded.card.approval.copy(state = state, messageDelivery = delivery, decidedAt = shown.now - 5.minutes)
        shown.copy(load = loaded.copy(card = loaded.card.copy(approval = approval)))
    }

    /** The index of the nearest ancestor that sets one. */
    private fun SemanticsNode.traversalIndex(): Float {
        var node: SemanticsNode? = this
        while (node != null) {
            node.config.getOrNull(SemanticsProperties.TraversalIndex)?.let { return it }
            node = node.parent
        }
        return 0f
    }
}

private const val EXPLAINER = "Your agent will reply on your behalf with the message below if you approve."
