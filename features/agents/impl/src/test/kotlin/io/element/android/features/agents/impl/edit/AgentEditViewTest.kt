/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AgentEditViewTest : RobolectricTest() {
    @Test
    fun `the name is closed until its bounds are known, and Save off`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AgentEditView(state = anAgentEditState(nameBounds = AsyncData.Loading(), canSave = false), onDone = {}) }
        onNodeWithTag(TestTags.spiralAgentEditName.value).assertIsNotEnabled()
        onNodeWithTag(TestTags.spiralAgentEditSave.value).assertIsNotEnabled()
    }

    @Test
    fun `Save sends Save, and Cancel stands for Back while there is something to save`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgentEditEvent>()
        setContent { AgentEditView(state = anAgentEditState(eventSink = events), onDone = {}) }
        onNodeWithTag(TestTags.spiralAgentEditSave.value).performClick()
        onNode(hasText(activity!!.getString(CommonStrings.action_cancel))).performClick()
        events.assertList(listOf(AgentEditEvent.Save, AgentEditEvent.Back))
    }

    @Test
    fun `a refused name says the save failed and why, never the server's words`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgentEditEvent>()
        setContent {
            AgentEditView(
                state = anAgentEditState(save = AsyncAction.Failure(AgentEditFailure(AgentEditFailure.Reason.NameInvalidCharacters)), eventSink = events),
                onDone = {},
            )
        }
        onNode(hasText(activity!!.getString(SpiralStrings.screen_agent_edit_failure))).assertExists()
        onNode(hasText(activity!!.getString(SpiralStrings.error_agent_name_invalid_characters))).assertExists()
        onNode(hasText(activity!!.getString(CommonStrings.action_ok))).performClick()
        events.assertSingle(AgentEditEvent.ClearError)
    }

    @Test
    fun `a save that succeeded closes the page once`() = runAndroidComposeUiTest<ComponentActivity> {
        var closes = 0
        setContent { AgentEditView(state = anAgentEditState(save = AsyncAction.Success(Unit)), onDone = { closes++ }) }
        waitForIdle()
        assertThat(closes).isEqualTo(1)
    }
}
