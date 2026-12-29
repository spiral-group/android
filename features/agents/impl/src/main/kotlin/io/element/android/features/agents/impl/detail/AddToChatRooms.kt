/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.roomselect.api.RoomSelectFilter

/** The chats [agentId] can be added to, as far as the store knows it now; `null` before its Matrix id is known. */
internal fun AgentsStore.addToChatFilter(agentId: AgentId): RoomSelectFilter.AddAgent? {
    val page = read(AgentsResource.Agent(agentId)).value.valueOrNull()
    val userId = page?.detail?.userId ?: read(AgentsResource.Spaces).value.valueOrNull()?.card(agentId)?.userId ?: return null
    return RoomSelectFilter.AddAgent(
        agentUserId = userId,
        excludedRoomIds = page?.rooms?.map { it.roomId }?.toSet().orEmpty(),
    )
}

/** What the picker would offer from the person's whole room list: joined rooms that aren't spaces, as upstream's picker, the filter's. */
internal fun RoomSelectFilter.AddAgent.offer(summaries: List<RoomSummary>): AddToChatOffer {
    val candidates = summaries.map { it.info }.filter { it.currentUserMembership == CurrentUserMembership.JOINED && !it.isSpace }
    // Every group chat, the agent's own too: the line says none lets the person invite, so one that does, anywhere, rules it out
    val groups = candidates.filter(::isGroupChat)
    return when {
        candidates.any(::accepts) -> AddToChatOffer.Rooms
        groups.isNotEmpty() && groups.none { it.roomPowerLevels?.canOwnUserInvite == true } -> AddToChatOffer.NoneMayInvite
        else -> AddToChatOffer.None
    }
}

internal enum class AddToChatOffer {
    Rooms,

    /** Group chats there are, and in none of them, the agent's included, may the person invite. */
    NoneMayInvite,
    None,
}
