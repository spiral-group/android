/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.timeline.components

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineRoomInfo
import io.element.android.features.messages.impl.timeline.model.event.RtcNotificationState
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomcall.api.anOngoingCallState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** A18: the running call's tile offers no Join while this app can't join a call (the iPhone's call, before K3). */
class SpiralCallTileJoinTest : RobolectricTest() {
    @Test
    fun `no Join on a running call while calls are unavailable`() = assertJoins(RoomCallState.Unavailable, count = 0)

    @Test
    fun `Join stays where calls are available`() = assertJoins(anOngoingCallState(), count = 1)

    private fun assertJoins(roomCallState: RoomCallState, count: Int) = runAndroidComposeUiTest<ComponentActivity> {
        setSafeContent {
            ElementPreview {
                ActiveCallTimelineItemView(
                    timelineRoomInfo = aTimelineRoomInfo(isDm = true).copy(roomCallState = roomCallState),
                    event = aTimelineItemEvent(),
                    state = RtcNotificationState.Active(
                        joinedMemberIds = listOf(A_USER_ID),
                        isJoined = false,
                        callStartTsMillis = null,
                        callIntent = CallIntent.AUDIO,
                    ),
                    isLastOutgoingMessage = false,
                    onLongClick = {},
                    onReadReceiptsClick = {},
                    onJoinCallClick = {},
                )
            }
        }
        onAllNodesWithText(RuntimeEnvironment.getApplication().getString(CommonStrings.action_join)).assertCountEquals(count)
    }
}
