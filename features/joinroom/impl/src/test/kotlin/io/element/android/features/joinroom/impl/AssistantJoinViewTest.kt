/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.joinroom.impl

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.invite.test.anInviteData
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.assertNoNodeWithText
import io.element.android.tests.testutils.assertNodeWithTextIsDisplayed
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** What the join screen draws of an assistant's invite (W10 § 5.7, ADR-0017). */
class AssistantJoinViewTest : RobolectricTest() {
    private val inviteData = anInviteData()

    @Test
    fun `the own assistant's invite is its page, which accepts only on Start`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<JoinRoomEvent>()
        setContent(anInvitedState(AssistantInvite.Own, events))
        events.assertEmpty()
        assertNoNodeWithText(R.string.screen_join_room_decline_and_block_button_title)
        assertNoNodeWithText(CommonStrings.action_decline)
        onNodeWithText(ELEMENT_PAGE).assertDoesNotExist()
        clickOn(SpiralStrings.screen_assistant_invite_start)
        events.assertSingle(JoinRoomEvent.AcceptInvite(inviteData))
    }

    @Test
    fun `while whose it is is read, the page is blank`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<JoinRoomEvent>(expectEvents = false)
        setContent(anInvitedState(AssistantInvite.Unconfirmed(isReading = true), events))
        onNodeWithText(ELEMENT_PAGE).assertDoesNotExist()
        assertNoNodeWithText(SpiralStrings.screen_assistant_invite_start)
    }

    @Test
    fun `otherwise Element's page`() = runAndroidComposeUiTest<ComponentActivity> {
        val invite = mutableStateOf<AssistantInvite>(AssistantInvite.None)
        setContent {
            SpiralJoinRoomContent(
                state = anInvitedState(invite.value, EventsRecorder<JoinRoomEvent>(expectEvents = false)),
                onBackClick = {},
            ) {
                Text(ELEMENT_PAGE)
            }
        }
        for (each in listOf(AssistantInvite.Unconfirmed(isReading = false), AssistantInvite.Undetermined, AssistantInvite.None)) {
            invite.value = each
            waitForIdle()
            onNodeWithText(ELEMENT_PAGE).assertExists()
        }
    }

    @Test
    fun `Element's page offers Decline only when the invite allows it`() = runAndroidComposeUiTest<ComponentActivity> {
        val invite = mutableStateOf<AssistantInvite>(AssistantInvite.None)
        setContent {
            JoinRoomView(
                state = anInvitedState(invite.value, EventsRecorder<JoinRoomEvent>(expectEvents = false)),
                onBackClick = {},
                onJoinSuccess = {},
                onKnockSuccess = {},
                onForgetSuccess = {},
                onCancelKnockSuccess = {},
                onDeclineInviteAndBlockUser = EnsureNeverCalledWithParam(),
            )
        }
        val cases = listOf(AssistantInvite.Unconfirmed(isReading = false) to false, AssistantInvite.Undetermined to true, AssistantInvite.None to true)
        for ((each, offersDecline) in cases) {
            invite.value = each
            waitForIdle()
            if (offersDecline) {
                assertNodeWithTextIsDisplayed(CommonStrings.action_decline)
                assertNodeWithTextIsDisplayed(R.string.screen_join_room_decline_and_block_button_title)
            } else {
                assertNoNodeWithText(CommonStrings.action_decline)
                assertNoNodeWithText(R.string.screen_join_room_decline_and_block_button_title)
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setContent(state: JoinRoomState) = setContent {
        SpiralJoinRoomContent(state = state, onBackClick = {}) { Text(ELEMENT_PAGE) }
    }

    private fun anInvitedState(invite: AssistantInvite, events: EventsRecorder<JoinRoomEvent>) = aJoinRoomState(
        contentState = aLoadedContentState(
            joinAuthorisationStatus = JoinAuthorisationStatus.IsInvited(inviteData, null),
            details = aLoadedDetailsRoom(isDm = true),
        ),
        assistantInvite = invite,
        eventSink = events,
    )

    private companion object {
        const val ELEMENT_PAGE = "Element's page"
    }
}
