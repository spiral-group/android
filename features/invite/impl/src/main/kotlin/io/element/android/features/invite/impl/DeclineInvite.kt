/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.invite.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.invite.api.SeenInvitesStore
import io.element.android.libraries.agents.api.AssistantChatGuard // AGENT-PLATFORM
import io.element.android.libraries.agents.api.AssistantInviteGuard // AGENT-PLATFORM
import io.element.android.libraries.agents.api.allowsDecline // AGENT-PLATFORM
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.push.api.notifications.NotificationCleaner
import timber.log.Timber // AGENT-PLATFORM

interface DeclineInvite {
    suspend operator fun invoke(
        roomId: RoomId,
        blockUser: Boolean,
        reportRoom: Boolean,
        reportReason: String?
    ): Result<RoomId>

    sealed class Exception : kotlin.Exception() {
        data object RoomNotFound : Exception()
        data object DeclineInviteFailed : Exception()
        data object ReportRoomFailed : Exception()
        data object BlockUserFailed : Exception()

        // AGENT-PLATFORM: the invite may be the person's own assistant's, whose chat is created once
        data object MayBeOwnAssistants : Exception()
    }
}

@ContributesBinding(SessionScope::class)
class DefaultDeclineInvite(
    private val client: MatrixClient,
    private val notificationCleaner: NotificationCleaner,
    private val seenInvitesStore: SeenInvitesStore,
    private val assistantInviteGuard: AssistantInviteGuard, // AGENT-PLATFORM
    private val assistantChatGuard: AssistantChatGuard, // AGENT-PLATFORM: AD63, the person's own agents aren't blocked
) : DeclineInvite {
    override suspend fun invoke(
        roomId: RoomId,
        blockUser: Boolean,
        reportRoom: Boolean,
        reportReason: String?
    ): Result<RoomId> {
        val room = client.getRoom(roomId) ?: return Result.failure(DeclineInvite.Exception.RoomNotFound)
        // AGENT-PLATFORM: every in-app decline comes here; the person's own assistant's chat is created once (W5 § 12.1, ADR-0017)
        if (!assistantInviteGuard.allowsDecline(roomId)) {
            room.close()
            Timber.w("Refusing to decline an invite that may be the person's own assistant's")
            return Result.failure(DeclineInvite.Exception.MayBeOwnAssistants)
        }
        room.use {
            room.leave()
                .onFailure { return Result.failure(DeclineInvite.Exception.DeclineInviteFailed) }
                .onSuccess {
                    notificationCleaner.clearMembershipNotificationForRoom(
                        sessionId = client.sessionId,
                        roomId = roomId
                    )
                    seenInvitesStore.markAsUnSeen(roomId)
                }

            // AGENT-PLATFORM: AD63, the decline and a report stand; an own agent, or one whose owner can't be read, isn't blocked
            var isBlockRefused = false
            if (blockUser) {
                val userIdToBlock = room.info().inviter?.userId
                if (userIdToBlock != null && !assistantChatGuard.allowsBlock(userIdToBlock)) { // AGENT-PLATFORM
                    isBlockRefused = true
                } else if (userIdToBlock != null) { // AGENT-PLATFORM
                    client
                        .ignoreUser(userIdToBlock)
                        .onFailure { return Result.failure(DeclineInvite.Exception.BlockUserFailed) }
                }
            }
            if (reportRoom) {
                room
                    .reportRoom(reportReason)
                    .onFailure { return Result.failure(DeclineInvite.Exception.ReportRoomFailed) }
            }
            // AGENT-PLATFORM: declined and reported, not blocked
            if (isBlockRefused) return Result.failure(DeclineInvite.Exception.BlockUserFailed)
        }
        return Result.success(roomId)
    }
}
