/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A chat with one's own agent: Activity, AI limit and Chats in the info card's place, as iOS's `SpiralOwnAgentSection` (W10 § 7.2). */
@Config(qualifiers = "h2048dp")
class SpiralRoomDetailsOwnAgentRowsTest : RobolectricTest() {
    private val agentId = AgentId.of("pa-1")
    private val assistant = UserId("@assistant-me:spiral.md")

    @Test
    fun `while whose the agent is is read, its three rows are placeholders`() = runAndroidComposeUiTest<ComponentActivity> {
        show(OwnAgentSlot.Reading) { _, _ -> }
        val loading = activity!!.getString(CommonStrings.common_loading)
        onAllNodes(hasContentDescription(loading).and(hasAnyAncestor(hasTestTag(SpiralRoomDetailsTags.INFO)))).assertCountEquals(3)
    }

    @Test
    fun `Activity comes first and opens the agent's activity`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<Pair<AgentId, OwnAgentPage>>()
        show(OwnAgentSlot.Own(agentId, assistant)) { id, page -> opened += id to page }
        val rows = listOf(SpiralStrings.screen_agent_activity_title, SpiralStrings.screen_agent_usage_title, SpiralStrings.screen_agent_detail_chats_section)
            .map { onNodeWithText(activity!!.getString(it)) }
        val tops = rows.map { it.getBoundsInRoot().top }
        assertThat(tops).isInStrictOrder()
        rows.first().performClick()
        assertThat(opened).containsExactly(agentId to OwnAgentPage.Activity)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(ownAgent: OwnAgentSlot, onOwnAgentClick: (AgentId, OwnAgentPage) -> Unit) {
        setContent {
            SpiralRoomDetailsView(
                state = aSpiralRoomDetailsState(
                    aDmRoomDetailsState().copy(roomType = RoomDetailsType.Dm(aDmRoomMember(userId = assistant))),
                    ownAgent = ownAgent,
                ),
                goBack = {},
                onActionClick = {},
                onShareRoom = null,
                openRoomMemberList = {},
                openRoomNotificationSettings = {},
                invitePeople = {},
                openAvatarPreview = { _, _ -> },
                openPollHistory = {},
                openMediaGallery = {},
                openAdminSettings = {},
                onJoinCallClick = {},
                onPinnedMessagesClick = {},
                onThreadsClick = {},
                onSecurityAndPrivacyClick = {},
                onProfileClick = {},
                onReportRoomClick = {},
                onOwnAgentClick = onOwnAgentClick,
                onAgentsClick = {},
                leaveRoomView = {},
            )
        }
    }
}
