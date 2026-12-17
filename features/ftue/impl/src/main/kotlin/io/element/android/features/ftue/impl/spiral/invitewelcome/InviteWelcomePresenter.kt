/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.StartDMResult
import io.element.android.libraries.matrix.api.room.startDM
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.ui.model.getAvatarData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

data class InviteWelcomeState(
    val inviterName: String,
    val inviterAvatar: AvatarData,
    val ownAvatar: AvatarData,
    val opening: AsyncAction<RoomId>,
    val eventSink: (InviteWelcomeEvent) -> Unit,
)

sealed interface InviteWelcomeEvent {
    /** Message, or the Say hello card: the chat with the inviter, found or made. */
    data object Message : InviteWelcomeEvent

    data object DismissError : InviteWelcomeEvent
}

/**
 * The welcome's page (W10 § 3.7): the inviter by name (never their whole ID) and both avatars. Message opens the chat with them: a
 * pending invite from them first (the SDK's look-up sees joined rooms only), else an existing chat, else a new one, made without a
 * confirmation sheet, since the button is the consent; never made before a sync has answered, while their invite may still be coming.
 */
@AssistedInject
class InviteWelcomePresenter(
    @Assisted private val inviter: Inviter,
    private val matrixClient: MatrixClient,
) : Presenter<InviteWelcomeState> {
    @AssistedFactory
    fun interface Factory {
        fun create(inviter: Inviter): InviteWelcomePresenter
    }

    @Composable
    override fun present(): InviteWelcomeState {
        val scope = rememberCoroutineScope()
        val me by matrixClient.userProfile.collectAsState()
        val opening = remember { mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized) }
        val name = InviteWelcomeRules.inviterName(inviter.displayName, inviter.userId.value)

        fun handle(event: InviteWelcomeEvent) {
            when (event) {
                InviteWelcomeEvent.Message -> if (!opening.value.isLoading()) scope.open(opening)
                InviteWelcomeEvent.DismissError -> opening.value = AsyncAction.Uninitialized
            }
        }

        return InviteWelcomeState(
            inviterName = name,
            inviterAvatar = AvatarData(inviter.userId.value, name, inviter.avatarUrl, AvatarSize.UserHeader),
            ownAvatar = me.getAvatarData(AvatarSize.UserHeader),
            opening = opening.value,
            eventSink = ::handle,
        )
    }

    private fun CoroutineScope.open(opening: MutableState<AsyncAction<RoomId>>) = launch {
        opening.value = AsyncAction.Loading
        // An invite from them may still be on its way: nothing is made before a sync has answered or it came
        val pending = when (val wait = waitForInviteOrSync(inviter.userId)) {
            null -> {
                opening.value = AsyncAction.Failure(IllegalStateException("The chats aren't read yet"))
                return@launch
            }
            else -> wait.invite
        }
        val roomId = pending ?: when (val dm = matrixClient.startDM(inviter.userId, createIfDmDoesNotExist = true, isEncryped = true)) {
            is StartDMResult.Success -> dm.roomId
            is StartDMResult.Failure -> {
                opening.value = AsyncAction.Failure(dm.throwable)
                return@launch
            }
            StartDMResult.DmDoesNotExist -> {
                opening.value = AsyncAction.Failure(IllegalStateException("No chat was made"))
                return@launch
            }
        }
        opening.value = AsyncAction.Success(roomId)
    }

    private class Wait(val invite: RoomId?)

    /**
     * The pending invite from [userId] as soon as the chats show it, or nothing once the chats have been read from a sync without it;
     * `null` when neither came in [SYNC_WAIT].
     *
     * The sync's state and the chats are separate flows: the state may say Running while the list still applies the response that
     * brought the invite. So a sync's answer without the invite is taken only after [SETTLE] more of the list, the invite ending it early.
     */
    private suspend fun waitForInviteOrSync(userId: UserId): Wait? {
        val roomListService = matrixClient.roomListService
        val allRooms = roomListService.allRooms
        fun inviteIn(summaries: List<RoomSummary>) = summaries.firstOrNull {
            it.info.currentUserMembership == CurrentUserMembership.INVITED && it.info.isDm && it.info.inviter?.userId == userId
        }?.roomId
        // The sync's state is watched too: the first sync may end after the list was loaded, with nothing else to say so
        val answer = withTimeoutOrNull(SYNC_WAIT) {
            combine(allRooms.summaries, allRooms.loadingState, roomListService.state) { summaries, loading, syncState ->
                val isSyncDone = syncState == RoomListService.State.Running || roomListService.isInitialSyncDone
                val isSynced = loading is RoomList.LoadingState.Loaded && isSyncDone
                Wait(inviteIn(summaries)).takeIf { it.invite != null || isSynced }
            }.filterNotNull().first()
        } ?: return null
        if (answer.invite != null) return answer
        // After SYNC_WAIT, not inside it: a sync that answers at its very end still gets its settle
        return Wait(withTimeoutOrNull(SETTLE) { allRooms.summaries.mapNotNull(::inviteIn).first() })
    }

    private companion object {
        val SYNC_WAIT = 10.seconds

        // A known limit, accepted by the operator on 2026-11-28 («Прийняти як відоме обмеження»): an invite later than this makes a second chat
        val SETTLE = 500.milliseconds
    }
}
