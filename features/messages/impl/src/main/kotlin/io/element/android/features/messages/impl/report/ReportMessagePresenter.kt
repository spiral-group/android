/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.report

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.libraries.agents.api.AssistantChatGuard
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.runUpdatingState
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@AssistedInject
class ReportMessagePresenter(
    private val room: JoinedRoom,
    @Assisted private val inputs: Inputs,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val assistantChatGuard: AssistantChatGuard, // AGENT-PLATFORM: W10 § 7.4, the own agents aren't blocked
) : Presenter<ReportMessageState> {
    data class Inputs(
        val eventId: EventId,
        val senderId: UserId,
    )

    @AssistedFactory
    interface Factory {
        fun create(inputs: Inputs): ReportMessagePresenter
    }

    @Composable
    override fun present(): ReportMessageState {
        val coroutineScope = rememberCoroutineScope()
        val reason = rememberTextFieldState()
        var blockUser by rememberSaveable { mutableStateOf(false) }
        val result: MutableState<AsyncAction<Unit>> = remember { mutableStateOf(AsyncAction.Uninitialized) }
        // AGENT-PLATFORM: an agent's tick waits for whose it is, a person's is there at once
        val offersBlockUser by produceState(initialValue = if (SpiralAgentId.kind(inputs.senderId.value) == null) true else null) {
            value = assistantChatGuard.allowsBlock(inputs.senderId)
        }

        fun handleEvent(event: ReportMessageEvent) {
            when (event) {
                ReportMessageEvent.ToggleBlockUser -> if (offersBlockUser == true) blockUser = !blockUser // AGENT-PLATFORM
                // AGENT-PLATFORM: an unoffered tick blocks nobody
                ReportMessageEvent.Report -> coroutineScope.report(
                    inputs.eventId,
                    inputs.senderId,
                    reason.text.toString(),
                    blockUser && offersBlockUser == true,
                    result,
                )
                ReportMessageEvent.ClearError -> result.value = AsyncAction.Uninitialized
            }
        }

        return ReportMessageState(
            reason = reason,
            blockUser = blockUser,
            offersBlockUser = offersBlockUser, // AGENT-PLATFORM
            result = result.value,
            eventSink = ::handleEvent,
        )
    }

    private fun CoroutineScope.report(
        eventId: EventId,
        userId: UserId,
        reason: String,
        blockUser: Boolean,
        result: MutableState<AsyncAction<Unit>>,
    ) = launch {
        result.runUpdatingState {
            // AGENT-PLATFORM: the guard has the last word, as before a Leave
            val userIdToBlock = userId.takeIf { blockUser && assistantChatGuard.allowsBlock(userId) }
            room.reportContent(eventId, reason, userIdToBlock)
                .onSuccess {
                    snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_report_submitted))
                }
        }
    }
}
