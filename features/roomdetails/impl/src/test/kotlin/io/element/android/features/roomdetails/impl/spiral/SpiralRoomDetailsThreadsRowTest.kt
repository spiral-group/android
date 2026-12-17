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
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.R
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** The Threads row (W10 § 7.2 About: media, pinned, polls, threads; iOS `aboutSection`, decision 344): the threads list lives here. */
@Config(qualifiers = "h2048dp")
class SpiralRoomDetailsThreadsRowTest : RobolectricTest() {
    @Test
    fun `a group's Threads row comes after Polls and opens the threads list`() = runAndroidComposeUiTest<ComponentActivity> {
        var opened = 0
        show(aRoomDetailsState()) { opened++ }
        assertAfterPolls()
        onNodeWithText(activity!!.getString(CommonStrings.common_threads)).performClick()
        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `a direct chat has the Threads row too`() = runAndroidComposeUiTest<ComponentActivity> {
        var opened = 0
        show(aDmRoomDetailsState()) { opened++ }
        assertAfterPolls()
        onNodeWithText(activity!!.getString(CommonStrings.common_threads)).performClick()
        assertThat(opened).isEqualTo(1)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertAfterPolls() {
        val polls = onNodeWithText(activity!!.getString(R.string.screen_polls_history_title)).getBoundsInRoot().top
        val threads = onNodeWithText(activity!!.getString(CommonStrings.common_threads)).getBoundsInRoot().top
        assertThat(threads).isGreaterThan(polls)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(details: RoomDetailsState, onThreadsClick: () -> Unit) {
        setContent {
            SpiralRoomDetailsView(
                state = aSpiralRoomDetailsState(details),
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
                onThreadsClick = onThreadsClick,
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
