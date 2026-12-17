/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.R
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A group's Agents row (A20, W10 § 7.2: People, then Agents, then Roles and permissions; iOS `peopleSection`). */
@Config(qualifiers = "h2048dp")
class SpiralRoomDetailsAgentsRowTest : RobolectricTest() {
    @Test
    fun `a group's Agents row sits between People and Roles, says how many, and opens the chat's tools`() = runAndroidComposeUiTest<ComponentActivity> {
        var opened = 0
        show(aRoomDetailsState(displayAdminSettings = true), agentsCount = 3) { opened++ }
        val agents = onNodeWithText(activity!!.getString(SpiralStrings.screen_room_details_agents))
        val people = onNodeWithText(activity!!.getString(CommonStrings.common_people)).getBoundsInRoot().top
        val roles = onNodeWithText(activity!!.getString(R.string.screen_room_details_roles_and_permissions)).getBoundsInRoot().top
        assertThat(listOf(people, agents.getBoundsInRoot().top, roles)).isInStrictOrder()
        assertThat(rowTexts()).containsExactly(activity!!.getString(SpiralStrings.screen_room_details_agents), "3").inOrder()
        agents.performClick()
        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `before its read the row is there already, without a number`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aRoomDetailsState(), agentsCount = null) {}
        // Never 0: a count read nothing yet
        assertThat(rowTexts()).containsExactly(activity!!.getString(SpiralStrings.screen_room_details_agents))
    }

    @Test
    fun `a one-to-one chat has no Agents row`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aDmRoomDetailsState(), agentsCount = 1) {}
        assertThat(onAllNodes(hasText(activity!!.getString(SpiralStrings.screen_room_details_agents))).fetchSemanticsNodes()).isEmpty()
    }

    /** What the row says, as TalkBack reads it. */
    private fun AndroidComposeUiTest<ComponentActivity>.rowTexts() =
        onNodeWithTag(SpiralRoomDetailsTags.AGENTS).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    private fun AndroidComposeUiTest<ComponentActivity>.show(details: RoomDetailsState, agentsCount: Int?, onAgentsClick: () -> Unit) {
        setContent {
            SpiralRoomDetailsView(
                // The count given as is, a one-to-one chat's too: the row's place alone decides
                state = aSpiralRoomDetailsState(details).copy(agentsCount = agentsCount),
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
                onOwnAgentClick = { _, _ -> },
                onAgentsClick = onAgentsClick,
                leaveRoomView = {},
            )
        }
    }
}
