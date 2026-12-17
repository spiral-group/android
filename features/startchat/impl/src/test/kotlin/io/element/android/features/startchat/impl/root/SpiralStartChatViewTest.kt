/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.startchat.impl.root

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.startchat.impl.R
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

class SpiralStartChatViewTest : RobolectricTest() {
    @Test
    fun `Element's invitation to the app is not there until Spiral's is`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aCreateRoomRootState()
        setSafeContent {
            StartChatView(
                state = state,
                onCloseClick = { lambdaError() },
                onNewRoomClick = { lambdaError() },
                onOpenDM = { lambdaError() },
                onInviteFriendsClick = { lambdaError() },
                onJoinByAddressClick = { lambdaError() },
                onRoomDirectorySearchClick = { lambdaError() },
                showsInviteFriends = false,
            )
        }
        onNodeWithText(activity!!.getString(R.string.screen_create_room_action_create_room)).assertExists()
        onNodeWithText(activity!!.getString(CommonStrings.action_invite_friends_to_app, state.applicationName)).assertDoesNotExist()
    }
}
