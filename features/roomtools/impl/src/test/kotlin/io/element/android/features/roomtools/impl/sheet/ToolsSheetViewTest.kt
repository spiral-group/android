/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomtools.impl.sheet

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.talkBackStops
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config

class ToolsSheetViewTest : RobolectricTest() {
    private val oneOwnAgent = ToolsSheetStatePreviewParam().values.first()

    @Test
    fun `TalkBack reads Back and the title before the agents`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ToolsSheetView(state = oneOwnAgent, onBackClick = {}) }
        val stops = talkBackStops()
        assertThat(stops.take(3))
            .containsExactly(activity!!.getString(CommonStrings.action_back), activity!!.getString(SpiralStrings.screen_chat_tools_title), oneOwnAgent.roomName)
            .inOrder()
    }

    @Test
    @Config(qualifiers = "h2048dp")
    fun `Add agent is drawn and tapped when offered, and absent when not`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<ToolsSheetEvent>()
        var state by mutableStateOf(oneOwnAgent.copy(eventSink = { events += it }))
        setContent { ToolsSheetView(state = state, onBackClick = {}) }
        val addAgent = activity!!.getString(SpiralStrings.screen_agent_sheet_add_agent)
        onNodeWithText(addAgent).performClick()
        assertThat(events).containsExactly(ToolsSheetEvent.AddAgent)
        state = state.copy(canAddAgent = false)
        onAllNodes(hasText(addAgent)).assertCountEquals(0)
    }

    @Test
    fun `someone who can't invite, in a room with no agents, is told so and whom to ask`() = runAndroidComposeUiTest<ComponentActivity> {
        val empty = SheetContent.Loaded(yours = persistentListOf(), others = persistentListOf())
        var state by mutableStateOf(oneOwnAgent.copy(content = empty, canAddAgent = false))
        setContent { ToolsSheetView(state = state, onBackClick = {}) }
        val cannotAddMembers = activity!!.getString(SpiralStrings.screen_native_call_assistants_reason_cannot_add_members)
        val askAnAdmin = activity!!.getString(SpiralStrings.screen_native_call_assistants_reason_ask_to_join_detail)
        onAllNodes(hasText(cannotAddMembers)).assertCountEquals(1)
        onAllNodes(hasText(askAnAdmin)).assertCountEquals(1)
        // Someone who may invite has «Add agent» instead
        state = state.copy(canAddAgent = true)
        onAllNodes(hasText(cannotAddMembers)).assertCountEquals(0)
        // A room with an agent in it shows the agent
        state = oneOwnAgent.copy(canAddAgent = false)
        onAllNodes(hasText(cannotAddMembers)).assertCountEquals(0)
        // So does a room with only someone else's agent
        state = ToolsSheetStatePreviewParam().values.elementAt(2).copy(canAddAgent = false)
        onAllNodes(hasText(cannotAddMembers)).assertCountEquals(0)
        // A failed load keeps its retry alone
        state = oneOwnAgent.copy(content = SheetContent.Failed, canAddAgent = false)
        onAllNodes(hasText(cannotAddMembers)).assertCountEquals(0)
        onAllNodes(hasText(activity!!.getString(SpiralStrings.screen_agent_sheet_load_failed))).assertCountEquals(1)
        // And so does loading
        state = oneOwnAgent.copy(content = SheetContent.Loading, canAddAgent = false)
        onAllNodes(hasText(cannotAddMembers)).assertCountEquals(0)
    }

    @Test
    fun `an agent's menu button says More, as on iOS, not User menu`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ToolsSheetView(state = oneOwnAgent, onBackClick = {}) }
        val more = activity!!.getString(SpiralStrings.screen_profile_action_more)
        onAllNodes(hasContentDescription(more).and(hasClickAction())).assertCountEquals(1)
        onAllNodes(hasContentDescription(activity!!.getString(CommonStrings.a11y_user_menu))).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "h2048dp")
    fun `someone else's agent has a menu only for someone who may remove it, with Remove from chat alone`() = runAndroidComposeUiTest<ComponentActivity> {
        val more = activity!!.getString(SpiralStrings.screen_profile_action_more)
        val others = ToolsSheetStatePreviewParam().values.elementAt(2)
        var state by mutableStateOf(others)
        setContent { ToolsSheetView(state = state, onBackClick = {}) }
        // Today's: someone else's agent has no menu
        onAllNodes(hasContentDescription(more)).assertCountEquals(0)
        val events = mutableListOf<ToolsSheetEvent>()
        val admins = ToolsSheetStatePreviewParam().values.elementAt(8)
        state = admins.copy(content = (admins.content as SheetContent.Loaded).copy(yours = persistentListOf()), eventSink = { events += it })
        // The person's own invite (Atlas, in their section, first), Juno, Orbit and someone else's invite
        onAllNodes(hasContentDescription(more)).assertCountEquals(4)
        onAllNodes(hasText(activity!!.getString(SpiralStrings.spiral_screen_room_member_list_pending_status))).assertCountEquals(2)
        onAllNodes(hasContentDescription(more))[0].performClick()
        // No profile in it: today's sheet opens none for someone else's agent
        onAllNodes(hasText(activity!!.getString(SpiralStrings.spiral_screen_bottom_sheet_manage_room_member_member_user_info))).assertCountEquals(0)
        onNodeWithText(activity!!.getString(SpiralStrings.screen_native_call_assistants_remove_from_chat)).performClick()
        assertThat(events).containsExactly(ToolsSheetEvent.AskRemoveFromChat(UserId("@assistant-e:spiral.test")))
    }

    @Test
    fun `the question says the agent's tools stop, and for an invite that it is cancelled`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(ToolsSheetStatePreviewParam().values.elementAt(9))
        setContent { ToolsSheetView(state = state, onBackClick = {}) }
        onNodeWithText(activity!!.getString(SpiralStrings.screen_room_agents_remove_from_chat_message, "Juno")).assertExists()
        state = ToolsSheetStatePreviewParam().values.elementAt(10)
        onNodeWithText(activity!!.getString(SpiralStrings.screen_room_agents_cancel_invite_message, "Lumen")).assertExists()
        onAllNodes(hasText(activity!!.getString(SpiralStrings.screen_room_agents_remove_from_chat_message, "Lumen"))).assertCountEquals(0)
    }
}
