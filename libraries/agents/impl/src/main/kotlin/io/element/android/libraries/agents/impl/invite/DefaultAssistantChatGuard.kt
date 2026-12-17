/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.invite

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.AssistantChatGuard
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.toState
import io.element.android.libraries.agents.api.ownerReadLimit
import io.element.android.libraries.agents.api.rules.AssistantChat
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.people.AgentOwnershipState
import io.element.android.libraries.spiralrules.people.AgentProfileRules
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

@ContributesBinding(SessionScope::class)
class DefaultAssistantChatGuard(
    private val client: MatrixClient,
    private val store: AgentsStore,
) : AssistantChatGuard {
    override suspend fun allowsLeave(roomId: RoomId, readsAgain: Boolean): Boolean {
        val room = client.getRoom(roomId)
        if (room == null) {
            Timber.w("Can't tell who a room that isn't there is with")
            return false
        }
        val others = room.use { AssistantChat.othersOf(it) }
        if (others == null) {
            Timber.w("Can't tell who a room is with: not left")
            return false
        }
        val assistant: UserId = AssistantChat.soleAssistant(others) ?: return true
        val ownership = readOwnership(assistant, readsAgain)
        return AssistantChat.offersLeave(ownership).also { if (!it) Timber.w("Not leaving an assistant's chat whose owner isn't known not to be the person") }
    }

    override suspend fun allowsBlock(userId: UserId): Boolean {
        if (SpiralAgentId.kind(userId.value) == null) return true
        val state = readOwnership(userId, readsAgain = true)?.toState() ?: AgentOwnershipState.Reading
        return AgentProfileRules.offersBlock(
            state,
            isBlocked = false
        ).also { if (!it) Timber.w("Not blocking an agent of the person's own, or not known not to be") }
    }

    override suspend fun allowsRemove(userId: UserId): Boolean {
        val kind = SpiralAgentId.kind(userId.value) ?: return true
        val state = readOwnership(userId, readsAgain = true)?.toState() ?: AgentOwnershipState.Reading
        return AgentProfileRules.offersRemove(kind, state).also { if (!it) Timber.w("Not removing the person's own assistant, or one not known not to be") }
    }

    /** Whose [agent] is once an answer came, or `null` when none came in time. The spaces are shown only while it is asked. */
    private suspend fun readOwnership(agent: UserId, readsAgain: Boolean): AgentOwnership? {
        val shown = store.show(AgentsResource.Spaces)
        return try {
            withTimeoutOrNull(ownerReadLimit) {
                // Read now: spaces read before the person's assistant existed say «someone else's» of it too
                if (readsAgain) store.reread(AgentsResource.Spaces)
                store.ownership(agent).first { it != AgentOwnership.Unknown(isReading = true) }
            }
        } finally {
            shown.close()
        }
    }
}
