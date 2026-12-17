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

/** What the picker would offer: joined rooms that aren't spaces, as upstream's picker, and what the filter accepts. */
internal fun RoomSelectFilter.offers(summaries: List<RoomSummary>): Boolean = summaries.any {
    it.info.currentUserMembership == CurrentUserMembership.JOINED && !it.info.isSpace && accepts(it.info)
}
