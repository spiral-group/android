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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** «People» counts people (operator, 2026-12-04): the hero's line and the People row, before and after the members are read. */
@Config(qualifiers = "h2048dp")
class SpiralRoomDetailsPeopleTest : RobolectricTest() {
    @Test
    fun `before the members are read the hero's held line says nothing to TalkBack`() = runAndroidComposeUiTest<ComponentActivity> {
        show(peopleCount = null)
        onAllNodes(hasText(" ", substring = false), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText("Members", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `once read, the hero and the People row say the people`() = runAndroidComposeUiTest<ComponentActivity> {
        show(peopleCount = 2)
        onNodeWithText("2 Members").assertIsDisplayed()
        onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(peopleCount: Long?) {
        setContent {
            SpiralRoomDetailsView(
                state = aSpiralRoomDetailsState(aRoomDetailsState(), peopleCount = peopleCount),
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
                onAgentsClick = {},
                leaveRoomView = {},
            )
        }
    }
}
