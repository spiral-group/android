/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.members

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A16-2 § 4.2: the members' first read draws rows of their shape, and a failure with none cached is an error state with Retry. */
class SpiralMemberListStatesTest : RobolectricTest() {
    private val navigator = object : RoomMemberListNavigator {
        override fun exitRoomMemberList() = Unit
        override fun openRoomMemberDetails(roomMemberId: UserId) = Unit
        override fun openInviteMembers() = Unit
    }

    @Test
    fun `the first read draws placeholder rows, not a bar over an empty list`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { RoomMemberListView(state = aRoomMemberListState(roomMembers = AsyncData.Loading()), navigator = navigator) }
        onNode(hasContentDescription(activity!!.getString(CommonStrings.common_loading))).assertExists()
    }

    @Test
    fun `a failed first read says so, and Retry asks again`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<RoomMemberListEvent>()
        setContent {
            RoomMemberListView(
                state = aRoomMemberListState(roomMembers = AsyncData.Failure(IllegalStateException("offline")), eventSink = { events += it }),
                navigator = navigator,
            )
        }
        onNodeWithText(activity!!.getString(CommonStrings.common_something_went_wrong)).assertExists()
        onNodeWithText("offline", substring = true).assertDoesNotExist()
        onNodeWithText(activity!!.getString(CommonStrings.action_retry)).performClick()
        assertThat(events).containsExactly(RoomMemberListEvent.Retry)
    }
}
