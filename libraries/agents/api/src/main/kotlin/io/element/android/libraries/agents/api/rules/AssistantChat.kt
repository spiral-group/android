/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/** A joined chat whose one other side is an assistant (W10 § 7.4). */
object AssistantChat {
    /** Enough records for a room of two, and those who left it. */
    private const val MEMBERS_TO_TELL = 50

    /**
     * Who else is in [room], as far as it decides whether the room is a chat with one assistant: the other side of a direct one, else
     * its heroes. A chat with a name of its own has none: with more than two members it is no chat with one, and is answered with no one
     * without a read; else its members are read. `null` when it can't be told, as when the members read don't add up to its count.
     */
    suspend fun othersOf(room: BaseRoom, isDm: Boolean = room.info().isDm): List<UserId>? {
        val info = room.info()
        return when {
            isDm -> listOfNotNull(room.getDirectRoomMember()?.userId).ifEmpty { info.heroes.map { it.userId } }.ifEmpty { null }
            info.heroes.isNotEmpty() -> info.heroes.map { it.userId }
            else -> othersByCount(info.activeMembersCount) { room.getMembers(limit = MEMBERS_TO_TELL).getOrNull() }
                ?.map { it.userId }
                ?.filter { it != room.sessionId }
        }
    }

    /**
     * The others of a chat without heroes, from its [activeMembersCount] and, when it is two or less, its members as [read]: they must
     * hold exactly that many active, or it can't be told.
     */
    suspend fun othersByCount(activeMembersCount: Long, read: suspend () -> List<RoomMember>?): List<RoomMember>? {
        if (activeMembersCount > 2) return emptyList()
        val active = read()?.filter { it.membership.isActive() } ?: return null
        return active.takeIf { it.size.toLong() == activeMembersCount }
    }

    /** The assistant a chat with these [others] is with: there is one other, and its id is an assistant's, on any server. */
    fun soleAssistant(others: List<UserId>): UserId? =
        others.singleOrNull()?.takeIf { SpiralAgentId.kind(it.value) == SpiralAgentId.Kind.Assistant }

    /**
     * The person's own assistant stays with their account, so its chat has no Leave. Nor has an assistant's whose owner isn't known,
     * also after a failed read: a failed read is never «not mine». `null`: nothing was asked.
     */
    fun offersLeave(ownership: AgentOwnership?): Boolean = when (ownership) {
        is AgentOwnership.Own -> ownership.card.kind != AgentKind.PersonalAssistant
        AgentOwnership.SomeoneElses -> true
        is AgentOwnership.Unknown, null -> false
    }
}
