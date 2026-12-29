/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.startchat.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.MessageDeadline
import io.element.android.libraries.agents.api.NamedOwnerDm
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.namedOwnerDm
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** What the person's chat with an agent is, before anything would create one. */
sealed interface AgentChat {
    data class Found(val roomId: RoomId) : AgentChat

    /** Someone else's agent: a chat with it is started as with a person. */
    data object NotOurs : AgentChat

    /**
     * The person's own agent whose chat the platform gives back, and none is created here: there is none on the device, or a read of
     * its page says the agent can't reach the person in it (`DECISIONS.md` 2026-11-30).
     */
    data class Own(val agentId: AgentId) : AgentChat

    /** An agent whose owner can't be told: it may be the person's own, whose chat comes from the server, so none is created here. */
    data object NeverCreated : AgentChat
}

/**
 * An agent's chat, as W5 § 4 says Message finds it: a joined one, else its pending invite, else the person's own is given back. For the
 * person's own agent Message does what its page does (`AgentDetailPresenter`): while a read of the page says the agent can't reach the
 * person, the platform gives that chat back even when the device holds another chat with the agent, which isn't it (operator,
 * `DECISIONS.md` 2026-11-30); while it says the agent can and names that chat, it opens once on the device, and the platform gives it
 * back when it doesn't come or was left («Завжди власний DM»); otherwise a pending invite from the agent comes before a joined chat.
 */
fun interface AgentChats {
    /** Each wait takes its share of [deadline], Message's one deadline, which the re-invite after it shares too. */
    suspend fun find(agentId: UserId, deadline: MessageDeadline): AgentChat
}

internal class AgentChatNotCreatedException : IllegalStateException("An agent's chat is created by the server")

@ContributesBinding(SessionScope::class)
class DefaultAgentChats(
    private val client: MatrixClient,
    private val agentsStore: AgentsStore,
) : AgentChats {
    override suspend fun find(agentId: UserId, deadline: MessageDeadline): AgentChat {
        // The SDK looks at joined rooms only
        client.findDM(agentId).getOrNull()?.let { return onDevice(agentId, chat = it, isInvite = false, deadline) }
        return when (val invite = pendingDirectInvite(agentId, deadline)) {
            is PendingInvite.Found -> onDevice(agentId, chat = invite.roomId, isInvite = true, deadline)
            // A held page of the person's own agent still says what to do, as iOS's Message; nothing else is made
            PendingInvite.Unknown -> heldOwn(agentId, deadline) ?: run {
                Timber.w("The room list couldn't be read: no chat is created with an agent")
                AgentChat.NeverCreated
            }
            PendingInvite.None -> withoutChat(agentId, deadline)
        }
    }

    /** A chat with the agent is on the device: it is opened, unless it is the person's own agent and its page says it can't reach them. */
    private suspend fun onDevice(agentId: UserId, chat: RoomId, isInvite: Boolean, deadline: MessageDeadline): AgentChat {
        // What the store holds is used as it is; only what it doesn't hold is read, each within half the time left
        val ownership = withTimeoutOrNull(deadline.stageWait) { heldOrReadOwnership(agentId) }
        if (ownership !is AgentOwnership.Own) {
            // Someone else's agent has no chat the platform could give back instead, nor one whose owner can't be told unless its page
            // is held
            val held = if (ownership is AgentOwnership.SomeoneElses) null else heldOwn(agentId, deadline)
            return held ?: AgentChat.Found(chat)
        }
        val detail = withTimeoutOrNull(deadline.stageWait) { heldOrReadDetail(ownership.card.id) }
        if (detail?.isOwnerDmReachable == false) return AgentChat.Own(ownership.card.id)
        // As the page: the chat it names, else, also for a read that didn't say, what is on the device, a pending invite from the agent
        // first: after a re-invite not accepted yet, that invite is the chat the agent reaches the person in, not another one they are in
        return when (val named = client.namedOwnerDm(detail, deadline.namedRoomWait)) {
            is NamedOwnerDm.Open -> AgentChat.Found(named.roomId)
            NamedOwnerDm.NotOnDevice -> AgentChat.Own(ownership.card.id)
            NamedOwnerDm.None -> AgentChat.Found(if (isInvite) chat else pendingInviteRoom(agentId, deadline) ?: chat)
        }
    }

    /** Nothing on the device: the person's own agent's chat is given back, someone else's is started as with a person. */
    private suspend fun withoutChat(agentId: UserId, deadline: MessageDeadline): AgentChat {
        val shown = agentsStore.show(AgentsResource.Spaces)
        val ownership = try {
            // Read now, even when held: spaces read before the person's assistant existed say «someone else's» of it too, and a DM
            // would be created with it
            withTimeoutOrNull(deadline.stageWait) {
                agentsStore.reread(AgentsResource.Spaces)
                agentsStore.ownership(agentId).first()
            }
        } finally {
            shown.close()
        }
        return when (ownership) {
            AgentOwnership.SomeoneElses -> AgentChat.NotOurs
            // The chat its page names may just not have come with the sync yet; else the platform gives it back
            is AgentOwnership.Own -> {
                val detail = withTimeoutOrNull(deadline.stageWait) { heldOrReadDetail(ownership.card.id) }
                val named = client.namedOwnerDm(detail, deadline.namedRoomWait)
                (named as? NamedOwnerDm.Open)?.let { AgentChat.Found(it.roomId) } ?: AgentChat.Own(ownership.card.id)
            }
            is AgentOwnership.Unknown, null -> heldOwn(agentId, deadline) ?: run {
                Timber.w("No chat is created with an agent that may be the person's own")
                AgentChat.NeverCreated
            }
        }
    }

    /**
     * Whose the agent is can't be told, but its page is held, which only the person's own agent's names an owner DM in or reads unreachable
     * (iOS's `agentIDWithUnreachableOwnerDM` and `heldOwnerDM`): unreachable, the platform gives the chat back; naming the room, that room
     * opens once on the device, else the platform gives it back, never another chat with the agent. `null` otherwise: the device's order.
     */
    private suspend fun heldOwn(agentId: UserId, deadline: MessageDeadline): AgentChat? {
        val held = agentsStore.heldDetail(agentId) ?: return null
        if (!held.isOwnerDmReachable) return AgentChat.Own(held.id)
        if (held.ownerDmRoomId == null) return null
        return when (val named = client.namedOwnerDm(held, deadline.namedRoomWait)) {
            is NamedOwnerDm.Open -> AgentChat.Found(named.roomId)
            NamedOwnerDm.NotOnDevice -> AgentChat.Own(held.id)
            NamedOwnerDm.None -> null
        }
    }

    /** Whose the agent is, as held; read only when the store can't say. A stale «someone else's» only opens the chat already there. */
    private suspend fun heldOrReadOwnership(agentId: UserId): AgentOwnership {
        val held = agentsStore.ownership(agentId).first()
        if (held !is AgentOwnership.Unknown) return held
        val shown = agentsStore.show(AgentsResource.Spaces)
        return try {
            agentsStore.reread(AgentsResource.Spaces)
            agentsStore.ownership(agentId).first()
        } finally {
            shown.close()
        }
    }

    /**
     * The agent's page as held, for `owner_dm_reachable` and the owner DM it names, as the page shows them; read only when it isn't held.
     * `null` when the read failed: that says neither, and what is on the device is opened, as the page does.
     */
    private suspend fun heldOrReadDetail(agentId: AgentId): AgentDetail? {
        val page = AgentsResource.Agent(agentId)
        agentsStore.read(page).value.valueOrNull()?.let { return it.detail }
        val shown = agentsStore.show(page)
        return try {
            agentsStore.reread(page)
            agentsStore.read(page).first { it !is AgentsRead.Loading }.valueOrNull()?.detail
        } finally {
            shown.close()
        }
    }

    private suspend fun pendingInviteRoom(inviter: UserId, deadline: MessageDeadline): RoomId? =
        (pendingDirectInvite(inviter, deadline) as? PendingInvite.Found)?.roomId

    /** Waits for the room list, which may not have come yet after a cold start. */
    private suspend fun pendingDirectInvite(inviter: UserId, deadline: MessageDeadline): PendingInvite {
        val summaries = withTimeoutOrNull(deadline.stageWait) { client.roomListService.allRooms.summaries.first() } ?: return PendingInvite.Unknown
        val roomId = summaries.firstOrNull { summary ->
            val info = summary.info
            info.isDirect && info.currentUserMembership == CurrentUserMembership.INVITED && info.inviter?.userId == inviter
        }?.roomId
        return if (roomId == null) PendingInvite.None else PendingInvite.Found(roomId)
    }

    private sealed interface PendingInvite {
        data class Found(val roomId: RoomId) : PendingInvite

        data object None : PendingInvite

        data object Unknown : PendingInvite
    }
}
