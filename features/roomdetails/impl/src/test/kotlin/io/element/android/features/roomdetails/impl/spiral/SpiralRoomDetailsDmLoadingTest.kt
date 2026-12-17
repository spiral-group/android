/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.R
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.aDmLoadingRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config
import io.element.android.features.userprofile.shared.R as UserProfileR

/**
 * A one-to-one chat while its other member is read (A17-3, moved from Element's view in A16-2): its rows are there, disabled, and take
 * their taps once the member is known; Share follows the person's link.
 */
@Config(qualifiers = "h2048dp")
class SpiralRoomDetailsDmLoadingTest : RobolectricTest() {
    private val daniel = UserId("@daniel:domain.com")
    private val loading = aDmLoadingRoomDetailsState()
    private val loaded = loading.copy(
        roomType = RoomDetailsType.Dm(otherMember = aDmRoomMember(userId = daniel)),
        isDmMemberLoading = false,
        offersLeave = true,
        dmOtherMemberDetailsState = aUserProfileState(userId = daniel),
    )

    @Test
    fun `the rows wait disabled while the member is read, then take their taps`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = show(aSpiralRoomDetailsState(loading), onShareRoom = null)
        val rows = listOf(
            activity!!.getString(R.string.screen_room_details_profile_row_title),
            activity!!.getString(UserProfileR.string.screen_dm_details_block_user),
            activity!!.getString(CommonStrings.action_leave_room),
        )
        rows.forEach { onNode(hasText(it).and(hasClickAction())).assertIsNotEnabled() }
        onNodeWithText(activity!!.getString(CommonStrings.common_people)).assertDoesNotExist()
        state.value = aSpiralRoomDetailsState(loaded)
        waitForIdle()
        rows.forEach { onNode(hasText(it).and(hasClickAction())).assertIsEnabled() }
    }

    @Test
    fun `without heroes, the handle's row holds a placeholder of its value`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aSpiralRoomDetailsState(loading.copy(heroes = persistentListOf())), onShareRoom = null)
        onNodeWithText(activity!!.getString(CommonStrings.common_username)).assertExists()
        onNodeWithText(daniel.value).assertDoesNotExist()
    }

    // 1.0.4 (DECISIONS 2026-11-30): the person's status under the name, as their profile says it
    @Test
    fun `a person's status is under the name`() = runAndroidComposeUiTest<ComponentActivity> {
        val status = DisplayedStatus.UserSet(UserStatus(emoji = "🌴", text = "On holiday"))
        val details = loaded.copy(roomType = RoomDetailsType.Dm(otherMember = aDmRoomMember(userId = daniel, displayedStatus = status)))
        val state = show(aSpiralRoomDetailsState(details), onShareRoom = null)
        val name = onNodeWithText(details.roomName).getUnclippedBoundsInRoot()
        val line = onNodeWithText("🌴 On holiday").getUnclippedBoundsInRoot()
        assertThat(line.top).isAtLeast(name.bottom)
        state.value = aSpiralRoomDetailsState(loaded)
        waitForIdle()
        onNodeWithText("🌴 On holiday").assertDoesNotExist()
    }

    @Test
    fun `More shares the person's link, and has no Share without one`() = runAndroidComposeUiTest<ComponentActivity> {
        var shared = 0
        val state = show(aSpiralRoomDetailsState(aDmRoomDetailsState()), onShareRoom = { shared++ })
        onNodeWithText(activity!!.getString(io.element.android.libraries.spiral.strings.SpiralStrings.screen_profile_action_more)).performClick()
        onNodeWithText(activity!!.getString(CommonStrings.action_share)).performClick()
        assertThat(shared).isEqualTo(1)
        state.value = aSpiralRoomDetailsState(aDmRoomDetailsState())
        onShare.value = null
        waitForIdle()
        onNodeWithText(activity!!.getString(io.element.android.libraries.spiral.strings.SpiralStrings.screen_profile_action_more)).performClick()
        onNodeWithText(activity!!.getString(CommonStrings.action_share)).assertDoesNotExist()
    }

    private val onShare = mutableStateOf<(() -> Unit)?>(null)

    private fun AndroidComposeUiTest<ComponentActivity>.show(first: SpiralRoomDetailsState, onShareRoom: (() -> Unit)?): MutableState<SpiralRoomDetailsState> {
        val state = mutableStateOf(first)
        onShare.value = onShareRoom
        setContent {
            SpiralRoomDetailsView(
                state = state.value,
                goBack = {},
                onActionClick = {},
                onShareRoom = onShare.value,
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
        return state
    }
}
