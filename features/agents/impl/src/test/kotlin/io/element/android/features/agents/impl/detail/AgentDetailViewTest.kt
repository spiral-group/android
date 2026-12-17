/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.giveLeftDisplayCutout
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AgentDetailViewTest : RobolectricTest() {
    @Test
    fun `the person who left their chat with the agent is told so and sent to the one Message`() = runAndroidComposeUiTest<ComponentActivity> {
        val recorder = EventsRecorder<AgentDetailEvent>()
        setContent {
            AgentDetailView(state = anAgentDetailState(isOwnerDmUnreachable = true, eventSink = recorder), onOpen = {}, onBackClick = {})
        }
        onAllNodesWithText("You left your chat with Olena · assistant, so it can't reach you. Tap Message to rejoin the chat.").assertCountEquals(1)
        // No second button: the banner only explains
        onAllNodes(hasText("Message") and hasClickAction()).assertCountEquals(1)
        onNodeWithTag(TestTags.spiralAgentMessage.value).performClick()
        recorder.assertSingle(AgentDetailEvent.Message)
    }

    @Test
    fun `Message spins while its chat is looked for or given back`() = runAndroidComposeUiTest<ComponentActivity> {
        val spinner = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)
        var isOpeningChat by mutableStateOf(false)
        setContent { AgentDetailView(state = anAgentDetailState(isOpeningChat = isOpeningChat), onOpen = {}, onBackClick = {}) }
        onAllNodes(hasTestTag(TestTags.spiralAgentMessage.value) and hasAnyDescendant(spinner), useUnmergedTree = true).assertCountEquals(0)
        isOpeningChat = true
        onAllNodes(hasTestTag(TestTags.spiralAgentMessage.value) and hasAnyDescendant(spinner), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `no banner while the chat is reachable`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AgentDetailView(state = anAgentDetailState(), onOpen = {}, onBackClick = {}) }
        onAllNodesWithText("so it can't reach you", substring = true).assertCountEquals(0)
    }

    // A guard (hardening 6b): in landscape on a phone with a camera hole, the page's back button and rows keep clear of it because
    // Material's default insets of a Scaffold and a top bar include the display cutout. A change of those defaults goes red here
    @Test
    fun `in landscape the page keeps clear of the camera hole on its side`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AgentDetailView(state = anAgentDetailState(), onOpen = {}, onBackClick = {}) }
        val cutout = (40 * density.density).toInt()
        giveLeftDisplayCutout(cutout)
        assertThat(onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot.left).isAtLeast(cutout.toFloat())
        assertThat(onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot.left).isAtLeast(cutout.toFloat())
    }
}
