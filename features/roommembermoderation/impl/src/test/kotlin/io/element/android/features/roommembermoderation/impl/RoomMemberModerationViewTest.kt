/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roommembermoderation.impl

import android.content.pm.ApplicationInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roommembermoderation.api.ModerationAction
import io.element.android.features.roommembermoderation.api.ModerationActionState
import io.element.android.features.roommembermoderation.api.RoomMemberModerationEvent
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EnsureNeverCalledWithTwoParams
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnceWithTwoParams
import io.element.android.tests.testutils.paragraphDirectionsOf
import io.element.android.tests.testutils.pressTag
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class RoomMemberModerationViewTest : RobolectricTest() {
    @Test
    fun `clicking on display profile action calls onSelectAction`() = runAndroidComposeUiTest {
        val user = anAlice()
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>(expectEvents = false)
        ensureCalledOnceWithTwoParams<ModerationAction, MatrixUser>(ModerationAction.DisplayProfile, user) { callback ->
            setRoomMemberModerationView(
                aRoomMembersModerationState(
                    selectedUser = user,
                    actions = listOf(
                        ModerationActionState(action = ModerationAction.DisplayProfile, isEnabled = true),
                    ),
                    eventSink = eventsRecorder
                ),
                onSelectAction = callback
            )
            clickOn(R.string.screen_bottom_sheet_manage_room_member_member_user_info)
            // Gives time for bottomsheet to hide
            mainClock.advanceTimeBy(1_000)
        }
    }

    @Test
    fun `clicking on kick user action calls onSelectAction`() = runAndroidComposeUiTest {
        val user = anAlice()
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>(expectEvents = false)
        ensureCalledOnceWithTwoParams<ModerationAction, MatrixUser>(ModerationAction.KickUser, user) { callback ->
            setRoomMemberModerationView(
                aRoomMembersModerationState(
                    selectedUser = user,
                    actions = listOf(
                        ModerationActionState(action = ModerationAction.KickUser, isEnabled = true),
                    ),
                    eventSink = eventsRecorder
                ),
                onSelectAction = callback
            )
            clickOn(R.string.screen_bottom_sheet_manage_room_member_remove)
            // Gives time for bottomsheet to hide
            mainClock.advanceTimeBy(1_000)
        }
    }

    @Test
    fun `clicking on ban user action calls onSelectAction`() = runAndroidComposeUiTest {
        val user = anAlice()
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>(expectEvents = false)
        ensureCalledOnceWithTwoParams<ModerationAction, MatrixUser>(ModerationAction.BanUser, user) { callback ->
            setRoomMemberModerationView(
                aRoomMembersModerationState(
                    selectedUser = user,
                    actions = listOf(
                        ModerationActionState(action = ModerationAction.BanUser, isEnabled = true),
                    ),
                    eventSink = eventsRecorder
                ),
                onSelectAction = callback
            )
            clickOn(R.string.screen_bottom_sheet_manage_room_member_ban)
            // Gives time for bottomsheet to hide
            mainClock.advanceTimeBy(1_000)
        }
    }

    @Test
    fun `clicking on unban user action calls onSelectAction`() = runAndroidComposeUiTest {
        val user = anAlice()
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>(expectEvents = false)
        ensureCalledOnceWithTwoParams<ModerationAction, MatrixUser>(ModerationAction.UnbanUser, user) { callback ->
            setRoomMemberModerationView(
                aRoomMembersModerationState(
                    selectedUser = user,
                    actions = listOf(
                        ModerationActionState(action = ModerationAction.UnbanUser, isEnabled = true),
                    ),
                    eventSink = eventsRecorder
                ),
                onSelectAction = callback
            )
            clickOn(R.string.screen_bottom_sheet_manage_room_member_unban)
            // Gives time for bottomsheet to hide
            mainClock.advanceTimeBy(1_000)
        }
    }

    @Test
    fun `clicking submit on kick confirmation dialog sends DoKickUser event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>()
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                kickUserAsyncAction = AsyncAction.ConfirmingNoParams,
                eventSink = eventsRecorder
            ),
        )
        pressTag(TestTags.dialogPositive.value)
        eventsRecorder.assertSingle(InternalRoomMemberModerationEvent.DoKickUser(reason = ""))
    }

    @Test
    fun `clicking dismiss on kick confirmation dialog sends Reset event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>()
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                kickUserAsyncAction = AsyncAction.ConfirmingNoParams,
                eventSink = eventsRecorder
            ),
        )
        pressTag(TestTags.dialogNegative.value)
        eventsRecorder.assertSingle(InternalRoomMemberModerationEvent.Reset)
    }

    @Test
    fun `clicking submit on ban confirmation dialog sends DoBanUser event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>()
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                banUserAsyncAction = AsyncAction.ConfirmingNoParams,
                eventSink = eventsRecorder
            ),
        )
        pressTag(TestTags.dialogPositive.value)
        eventsRecorder.assertSingle(InternalRoomMemberModerationEvent.DoBanUser(reason = ""))
    }

    @Test
    fun `clicking dismiss on ban confirmation dialog sends Reset event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>()
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                banUserAsyncAction = AsyncAction.ConfirmingNoParams,
                eventSink = eventsRecorder
            ),
        )
        pressTag(TestTags.dialogNegative.value)
        eventsRecorder.assertSingle(InternalRoomMemberModerationEvent.Reset)
    }

    @Test
    fun `clicking confirm on unban confirmation dialog sends DoUnbanUser event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>()
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                unbanUserAsyncAction = AsyncAction.ConfirmingNoParams,
                eventSink = eventsRecorder
            ),
        )
        pressTag(TestTags.dialogPositive.value)
        eventsRecorder.assertSingle(InternalRoomMemberModerationEvent.DoUnbanUser(""))
    }

    @Test
    fun `clicking dismiss on unban confirmation dialog sends Reset event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>()
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                unbanUserAsyncAction = AsyncAction.ConfirmingNoParams,
                eventSink = eventsRecorder
            ),
        )
        pressTag(TestTags.dialogNegative.value)
        eventsRecorder.assertSingle(InternalRoomMemberModerationEvent.Reset)
    }

    @Test
    fun `disabled actions are not clickable`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomMemberModerationEvent>(expectEvents = false)
        setRoomMemberModerationView(
            aRoomMembersModerationState(
                selectedUser = anAlice(),
                actions = listOf(
                    ModerationActionState(action = ModerationAction.KickUser, isEnabled = false),
                ),
                eventSink = eventsRecorder
            ),
        )
        clickOn(R.string.screen_bottom_sheet_manage_room_member_remove)
    }

    /** AGENT-PLATFORM: A member without a name is headed by the ID in the sheet: left to right on an RTL screen. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    // The sheet is its own window: its direction comes from the configuration (Arabic, RTL), not from the composition
    @Config(qualifiers = "ar-ldrtl")
    fun `a nameless member's ID heads the sheet left to right on a right-to-left screen`() = runAndroidComposeUiTest<ComponentActivity> {
        val user = MatrixUser(userId = UserId("@ali:server.org"), displayName = null)
        // The app declares supportsRtl; Robolectric's test application doesn't, so the sheet's window would stay left to right
        activity!!.applicationInfo.flags = activity!!.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        setSafeContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                RoomMemberModerationView(
                    state = aRoomMembersModerationState(
                        selectedUser = user,
                        actions = listOf(ModerationActionState(action = ModerationAction.DisplayProfile, isEnabled = true)),
                    ),
                    onSelectAction = { _, _ -> },
                    onAvatarClick = {},
                )
            }
        }
        assertThat(paragraphDirectionsOf("@ali:server.org")).containsExactly(ResolvedTextDirection.Ltr)
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setRoomMemberModerationView(
    state: InternalRoomMemberModerationState,
    onSelectAction: (ModerationAction, MatrixUser) -> Unit = EnsureNeverCalledWithTwoParams(),
    onAvatarClick: (MatrixUser) -> Unit = EnsureNeverCalledWithParam(),
) {
    setSafeContent {
        RoomMemberModerationView(
            state = state,
            onSelectAction = onSelectAction,
            onAvatarClick = onAvatarClick,
        )
    }
}
