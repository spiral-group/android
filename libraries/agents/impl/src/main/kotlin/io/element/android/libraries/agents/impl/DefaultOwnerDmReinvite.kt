/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.MessageDeadline
import io.element.android.libraries.agents.api.OwnerDmMembership
import io.element.android.libraries.agents.api.OwnerDmReinvite
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.jvm.optionals.getOrNull

@ContributesBinding(SessionScope::class)
class DefaultOwnerDmReinvite(
    private val repository: AgentsRepository,
    private val matrixClient: MatrixClient,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : OwnerDmReinvite {
    override suspend fun reinvite(agentId: AgentId, deadline: MessageDeadline, waitsForAnInvite: Boolean): OwnerDmReinviteResult =
        when (val invited = ask(agentId)) {
            is AgentsResult.Success -> {
                val roomId = invited.value.roomId
                // The room the person left is on the device already: it is waited for in the membership the platform answered
                val awaited = when (invited.value.membership) {
                    OwnerDmMembership.Joined -> setOf(CurrentUserMembership.JOINED)
                    OwnerDmMembership.Invited -> setOf(CurrentUserMembership.INVITED)
                    OwnerDmMembership.Unknown -> setOf(CurrentUserMembership.JOINED, CurrentUserMembership.INVITED)
                }
                // Its share of Message's deadline, taken now that the platform answered. An invite a caller doesn't wait for is taken from
                // the answer: the sync could run out the deadline, and the invite opens for the person's accept all the same
                val isTakenAsAnswered = !waitsForAnInvite && invited.value.membership == OwnerDmMembership.Invited
                if (!isTakenAsAnswered) {
                    withTimeoutOrNull(deadline.stageWait) {
                        matrixClient.getRoomInfoFlow(roomId).firstOrNull { it.getOrNull()?.currentUserMembership in awaited }
                    }
                }
                OwnerDmReinviteResult.Room(roomId, invited.value.membership)
            }
            is AgentsResult.Failure -> {
                Timber.w("The agent's chat wasn't given back: %s", invited.error)
                invited.error.reinviteFailure()
            }
        }

    /**
     * The platform's answer outlives the caller: past Message's deadline it is still recorded for every screen (the repository does), as
     * iOS's `hasPassed`; only nothing opens then.
     */
    private suspend fun ask(agentId: AgentId) = sessionCoroutineScope.async { repository.inviteOwnerToDm(agentId) }.await()
}

private fun AgentsError.reinviteFailure(): OwnerDmReinviteResult.Failed = when (this) {
    AgentsError.AgentPaused -> OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_agent_paused, canRetry = false)
    // A new chat was made less than a minute ago
    AgentsError.Server(HTTP_TOO_MANY_REQUESTS) -> OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_rate_limited, canRetry = false)
    AgentsError.HomeserverRefused -> OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_setup_failed, canRetry = false)
    else -> OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
}

private const val HTTP_TOO_MANY_REQUESTS = 429
