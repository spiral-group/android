/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.joinroom.impl

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.cash.turbine.Event
import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent
import io.element.android.features.invite.api.acceptdecline.ConfirmingDeclineInvite
import io.element.android.features.invite.api.acceptdecline.anAcceptDeclineInviteState
import io.element.android.features.invite.api.toInviteData
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.agents.test.FakeAssistantInviteWatch
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembershipDetails
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.aRoomPreview
import io.element.android.libraries.matrix.test.room.aRoomPreviewInfo
import io.element.android.libraries.matrix.test.spaces.FakeSpaceRoomList
import io.element.android.libraries.matrix.test.spaces.FakeSpaceService
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.util.Optional

/** The join screen of an invite that may be the person's own assistant's (W5 § 12, ADR-0017). */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantJoinPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val assistant = UserId("@assistant-ann:spiral.md")
    private val roomInfo = aRoomInfo(currentUserMembership = CurrentUserMembership.INVITED, isDm = true)
    private val inviteData = roomInfo.toInviteData()

    @Test
    fun `the own assistant's invite accepts nothing by itself, and a decline goes to the dialog that asks the guard`() = runTest {
        val events = lambdaRecorder { _: AcceptDeclineInviteEvent -> }
        val watch = FakeAssistantInviteWatch().apply { givenState(A_ROOM_ID, AssistantInvite.Own) }
        createJoinRoomPresenter(
            matrixClient = aClient(inviter = assistant),
            acceptDeclineInvitePresenter = { anAcceptDeclineInviteState(eventSink = events) },
            assistantInviteWatch = watch,
        ).test {
            val state = awaitUntil { it.assistantInvite == AssistantInvite.Own }
            assertThat(watch.candidates).containsExactly(AssistantInviteCandidate(A_ROOM_ID, assistant))
            // Showing it accepts nothing
            events.assertions().isNeverCalled()
            state.eventSink(JoinRoomEvent.DeclineInvite(inviteData, blockUser = false))
            events.assertions().isCalledOnce()
                .with(value(AcceptDeclineInviteEvent.DeclineInvite(inviteData, blockUser = false, shouldConfirm = true)))
            state.eventSink(JoinRoomEvent.AcceptInvite(inviteData))
            events.assertions().isCalledExactly(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `no answer yet is a blank wait, and a later retry doesn't bring it back`() = runTest {
        val watch = FakeAssistantInviteWatch()
        createJoinRoomPresenter(matrixClient = aClient(inviter = assistant), assistantInviteWatch = watch).test {
            // The watch hasn't answered
            val waiting = awaitUntil { it.contentState is ContentState.Loaded }
            assertThat(waiting.assistantInvite).isEqualTo(AssistantInvite.Unconfirmed(isReading = true))
            watch.givenState(A_ROOM_ID, AssistantInvite.Unconfirmed(isReading = false))
            awaitUntil { it.assistantInvite == AssistantInvite.Unconfirmed(isReading = false) }
            // A retry reads again: Element's page stays, without Decline
            watch.givenState(A_ROOM_ID, AssistantInvite.Unconfirmed(isReading = true))
            runCurrent()
            watch.givenState(A_ROOM_ID, AssistantInvite.Undetermined)
            runCurrent()
            val items = cancelAndConsumeRemainingEvents().mapNotNull { (it as? Event.Item)?.value?.assistantInvite }
            assertThat(items).doesNotContain(AssistantInvite.Unconfirmed(isReading = true))
            assertThat(items.last()).isEqualTo(AssistantInvite.Undetermined)
        }
    }

    @Test
    fun `a direct invite whose sender isn't known offers no decline`() = runTest {
        val watch = FakeAssistantInviteWatch()
        createJoinRoomPresenter(matrixClient = aClient(inviter = null), assistantInviteWatch = watch).test {
            assertThat(awaitUntil { it.contentState is ContentState.Loaded }.assistantInvite).isEqualTo(AssistantInvite.Unconfirmed(isReading = false))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a decline dialog goes when the answer turns to own`() = runTest {
        val events = lambdaRecorder { _: AcceptDeclineInviteEvent -> }
        val watch = FakeAssistantInviteWatch().apply { givenState(A_ROOM_ID, AssistantInvite.Undetermined) }
        val declineAction = MutableStateFlow<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        createJoinRoomPresenter(
            matrixClient = aClient(inviter = assistant),
            acceptDeclineInvitePresenter = {
                val action by declineAction.collectAsState()
                anAcceptDeclineInviteState(declineAction = action, eventSink = events)
            },
            assistantInviteWatch = watch,
        ).test {
            awaitUntil { it.assistantInvite == AssistantInvite.Undetermined }
            // Opened while it was allowed
            declineAction.value = ConfirmingDeclineInvite(inviteData, blockUser = false)
            awaitUntil { it.acceptDeclineInviteState.declineAction is ConfirmingDeclineInvite }
            events.assertions().isNeverCalled()
            watch.givenState(A_ROOM_ID, AssistantInvite.Own)
            awaitUntil { it.assistantInvite == AssistantInvite.Own }
            events.assertions().isCalledOnce().with(value(AcceptDeclineInviteEvent.DismissDialog))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a person's invite is the screen it always was`() = runTest {
        val watch = FakeAssistantInviteWatch()
        createJoinRoomPresenter(matrixClient = aClient(inviter = UserId("@bob:spiral.md")), assistantInviteWatch = watch).test {
            val state = awaitUntil { it.contentState is ContentState.Loaded }
            assertThat(state.assistantInvite).isEqualTo(AssistantInvite.None)
            assertThat(watch.candidates).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<JoinRoomState>.awaitUntil(predicate: (JoinRoomState) -> Boolean): JoinRoomState {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }

    private fun aClient(inviter: UserId?) = FakeMatrixClient(
        getNotJoinedRoomResult = { _, _ ->
            Result.success(
                aRoomPreview(
                    info = aRoomPreviewInfo(numberOfJoinedMembers = 2),
                    roomMembershipDetails = {
                        Result.success(
                            RoomMembershipDetails(
                                currentUserMember = aRoomMember(userId = A_USER_ID),
                                senderMember = inviter?.let { aRoomMember(userId = it) },
                            )
                        )
                    },
                )
            )
        },
        spaceService = FakeSpaceService(spaceRoomListResult = { FakeSpaceRoomList() }),
    ).apply {
        getRoomInfoFlowLambda = { _ -> flowOf(Optional.of(roomInfo)) }
    }
}
