/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.leaveroom.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Inject
import io.element.android.features.leaveroom.api.LeaveRoomEvent
import io.element.android.features.leaveroom.api.LeaveRoomState
import io.element.android.libraries.agents.api.AssistantChatGuard // AGENT-PLATFORM
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.runCatchingUpdatingState
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.powerlevels.usersWithRole
import io.element.android.libraries.push.api.notifications.conversations.NotificationConversationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job // AGENT-PLATFORM
import kotlinx.coroutines.delay // AGENT-PLATFORM
import kotlinx.coroutines.ensureActive // AGENT-PLATFORM
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds // AGENT-PLATFORM

@Inject
class LeaveRoomPresenter(
    private val client: MatrixClient,
    private val dispatchers: CoroutineDispatchers,
    private val notificationConversationService: NotificationConversationService,
    private val assistantChatGuard: AssistantChatGuard, // AGENT-PLATFORM
) : Presenter<LeaveRoomState> {
    @Composable
    override fun present(): LeaveRoomState {
        val scope = rememberCoroutineScope()
        val alertJob = remember { mutableStateOf<Job?>(null) } // AGENT-PLATFORM
        val leaveAction = remember { mutableStateOf<AsyncAction<Unit>>(AsyncAction.Uninitialized) }
        // AGENT-PLATFORM: the room whose leave the question just read the agent spaces for: confirming it doesn't read them again
        val checkedRoom = remember { mutableStateOf<RoomId?>(null) }
        return InternalLeaveRoomState(
            leaveAction = leaveAction.value,
        ) { event ->
            when (event) {
                is LeaveRoomEvent.LeaveRoom ->
                    if (event.needsConfirmation) {
                        alertJob.value = scope.showLeaveRoomAlert(roomId = event.roomId, leaveAction = leaveAction, checkedRoom = checkedRoom) // AGENT-PLATFORM
                    } else {
                        scope.leaveRoom(roomId = event.roomId, leaveAction = leaveAction, readsAgain = checkedRoom.value != event.roomId) // AGENT-PLATFORM
                    }
                // AGENT-PLATFORM
                LeaveRoomEvent.DismissDialog -> {
                    // The question may be on its way
                    val wasAsking = alertJob.value?.isActive == true
                    alertJob.value?.cancel()
                    if (wasAsking || leaveAction.value.isConfirming() || leaveAction.value.isFailure()) {
                        leaveAction.value = AsyncAction.Uninitialized
                    }
                }
                InternalLeaveRoomEvent.ResetState -> leaveAction.value = AsyncAction.Uninitialized
            }
        }
    }

    private fun CoroutineScope.showLeaveRoomAlert(
        roomId: RoomId,
        leaveAction: MutableState<AsyncAction<Unit>>,
        checkedRoom: MutableState<RoomId?>, // AGENT-PLATFORM
    ) = launch(dispatchers.io) {
        val room = client.getRoom(roomId)
        if (room == null) {
            Timber.e("Unable to find room $roomId to leave it")
            ensureActive() // AGENT-PLATFORM: dismissed meanwhile
            leaveAction.value = AsyncAction.Failure(RoomNotFoundException(roomId))
            return@launch
        }
        // AGENT-PLATFORM: the person's own assistant stays with their account; nothing is asked of a chat that won't be left (W10 § 7.4).
        // A read of the agent spaces may take a moment: the wait shows only then, not as a flash before every question.
        val wait = launch {
            delay(WAIT_SHOWN_AFTER)
            leaveAction.value = AsyncAction.Loading
        }
        val allowsLeave = assistantChatGuard.allowsLeave(roomId)
        wait.cancel()
        if (!allowsLeave) {
            room.close()
            ensureActive()
            leaveAction.value = AsyncAction.Failure(AssistantChatNotLeftException(roomId))
            return@launch
        }
        checkedRoom.value = roomId
        room.use {
            val roomInfo = room.roomInfoFlow.first()
            val confirmation = when { // AGENT-PLATFORM
                roomInfo.isDm -> Confirmation.Dm(roomId)
                room.isLastOwner() && roomInfo.joinedMembersCount > 1L -> Confirmation.LastOwnerInRoom(roomId)
                // If unknown, assume the room is private
                roomInfo.isPublic == null || roomInfo.isPublic == false -> Confirmation.PrivateRoom(roomId)
                roomInfo.joinedMembersCount == 1L -> Confirmation.LastUserInRoom(roomId)
                else -> Confirmation.Generic(roomId)
            }
            ensureActive() // AGENT-PLATFORM: dismissed meanwhile
            leaveAction.value = confirmation
        }
    }

    private fun CoroutineScope.leaveRoom(
        roomId: RoomId,
        leaveAction: MutableState<AsyncAction<Unit>>,
        readsAgain: Boolean, // AGENT-PLATFORM
    ) = launch(dispatchers.io) {
        leaveAction.runCatchingUpdatingState {
            val room = client.getRoom(roomId) ?: throw RoomNotFoundException(roomId)
            // AGENT-PLATFORM: whatever asked for it, the own assistant's chat isn't left (W10 § 7.4)
            if (!assistantChatGuard.allowsLeave(roomId, readsAgain)) {
                room.close()
                throw AssistantChatNotLeftException(roomId)
            }
            room.use {
                room
                    .leave()
                    .onSuccess { notificationConversationService.onLeftRoom(client.sessionId, roomId) }
                    .onFailure { error -> Timber.e(error, "Error while leaving room ${room.roomId}") }
                    .getOrThrow()
            }
        }
    }

    private suspend fun BaseRoom.isLastOwner(): Boolean {
        if (roomInfoFlow.value.isDm) {
            // DMs are not owned by the user, so we can return false
            return false
        } else {
            val hasPrivilegedCreatorRole = roomInfoFlow.value.privilegedCreatorRole
            if (!hasPrivilegedCreatorRole) return false
            val owners = usersWithRole { role -> role is RoomMember.Role.Owner }.first()
            return owners.size == 1 && owners.first().userId == sessionId
        }
    }
}

// AGENT-PLATFORM: as Chats' placeholders
private val WAIT_SHOWN_AFTER = 250.milliseconds

internal class RoomNotFoundException(roomId: RoomId) : IllegalStateException("Room $roomId not found")

// AGENT-PLATFORM
internal class AssistantChatNotLeftException(roomId: RoomId) : IllegalStateException("Room $roomId is with an assistant that may be the person's own")
