/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl

import androidx.compose.runtime.MutableState
import dev.zacsweers.metro.ContributesBinding
import im.vector.app.features.analytics.plan.CreatedRoom
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.startchat.api.AgentChatNotGivenBackException // AGENT-PLATFORM
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.agents.api.OwnerDmReinvite // AGENT-PLATFORM
import io.element.android.libraries.agents.api.OwnerDmReinviteResult // AGENT-PLATFORM
import io.element.android.libraries.agents.api.WithinDeadline // AGENT-PLATFORM
import io.element.android.libraries.agents.api.withinMessageDeadline // AGENT-PLATFORM
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.StartDMResult
import io.element.android.libraries.matrix.api.room.startDM
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiral.strings.SpiralStrings // AGENT-PLATFORM
import io.element.android.libraries.spiralrules.people.SpiralAgentId // AGENT-PLATFORM
import io.element.android.services.analytics.api.AnalyticsService
import kotlin.time.TimeSource // AGENT-PLATFORM

@ContributesBinding(SessionScope::class)
class DefaultStartDMAction(
    private val matrixClient: MatrixClient,
    private val analyticsService: AnalyticsService,
    private val sessionEnterpriseService: SessionEnterpriseService,
    private val agentChats: AgentChats, // AGENT-PLATFORM
    private val ownerDmReinvite: OwnerDmReinvite, // AGENT-PLATFORM
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic, // AGENT-PLATFORM: Message's deadline; virtual in tests
) : StartDMAction {
    override suspend fun execute(
        matrixUser: MatrixUser,
        createIfDmDoesNotExist: Boolean,
        actionState: MutableState<AsyncAction<RoomId>>,
    ) {
        actionState.value = AsyncAction.Loading
        // AGENT-PLATFORM: an agent's chat is the server's to create, once; a second room would be lost on it (W5 § 4, § 12.1)
        if (SpiralAgentId.kind(matrixUser.userId.value) != null) {
            // One deadline for the whole of it, the re-invite included, as iOS's Message: past it the person is told the chat couldn't open
            val answer = withinMessageDeadline<AsyncAction<RoomId>?>(timeSource) { deadline ->
                when (val chat = agentChats.find(matrixUser.userId, deadline)) {
                    is AgentChat.Found -> AsyncAction.Success(chat.roomId)
                    AgentChat.NotOurs -> null
                    // The person left or declined it, or the agent can't reach them in it: the platform invites them back, as iOS's
                    // Message does (1.0.4 defect 5; DECISIONS.md 2026-11-30)
                    is AgentChat.Own -> when (val back = ownerDmReinvite.reinvite(chat.agentId, deadline)) {
                        is OwnerDmReinviteResult.Room -> AsyncAction.Success(back.roomId)
                        is OwnerDmReinviteResult.Failed -> AsyncAction.Failure(AgentChatNotGivenBackException(back.messageResId, back.canRetry))
                    }
                    AgentChat.NeverCreated -> AsyncAction.Failure(AgentChatNotCreatedException())
                }
            }
            val outcome = when (answer) {
                is WithinDeadline.Done -> answer.value
                WithinDeadline.Passed -> AsyncAction.Failure(
                    AgentChatNotGivenBackException(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
                )
            }
            if (outcome != null) {
                actionState.value = outcome
                return
            }
        }
        when (val result = matrixClient.startDM(
            userId = matrixUser.userId,
            createIfDmDoesNotExist = createIfDmDoesNotExist,
            isEncryped = !sessionEnterpriseService.isEncryptionDisabledByHomeserver(),
        )) {
            is StartDMResult.Success -> {
                if (result.isNew) {
                    analyticsService.capture(CreatedRoom(isDM = true))
                }
                actionState.value = AsyncAction.Success(result.roomId)
            }
            is StartDMResult.Failure -> {
                actionState.value = AsyncAction.Failure(result.throwable)
            }
            StartDMResult.DmDoesNotExist -> {
                val identityState = matrixClient.encryptionService.getUserIdentity(matrixUser.userId, fallbackToServer = false).getOrNull()
                actionState.value = ConfirmingStartDmWithMatrixUser(
                    matrixUser = matrixUser,
                    isUserIdentityUnknown = identityState == null
                )
            }
        }
    }
}
