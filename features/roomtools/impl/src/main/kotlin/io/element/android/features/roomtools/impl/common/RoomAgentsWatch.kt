/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/**
 * While the chat's tools show, the room's joined agents, as the room sees them, go to the store (iOS `wakeCataloguesOnAnAgentsJoin`, 1.0.4
 * dev walk): a just-added agent's join wakes its tools catalog that waits for the platform to see it, instead of the 503's `Retry-After`
 * alone. A member list not read yet says nothing; the same agents again change nothing. Runs until cancelled.
 */
internal suspend fun publishRoomAgents(room: BaseRoom, store: AgentsStore) = coroutineScope {
    // The member list is read on demand: once now, and again each time the room's joined count moves, as it does when an agent joins
    launch {
        room.roomInfoFlow.map { it.joinedMembersCount }.distinctUntilChanged().collect { runCatchingExceptions { room.updateMembers() } }
    }
    room.membersStateFlow
        .mapNotNull { joinedAgents(it, room.sessionId) }
        .distinctUntilChanged()
        .collect { store.roomAgentsChanged(room.roomId, it) }
}

/**
 * The agents of the person's own server joined in a member list; `null` while the list isn't read (empty: a joined room has at least the
 * person), so a list read in two steps doesn't make the agents in it look newly joined.
 */
internal fun joinedAgents(state: RoomMembersState, ownUserId: UserId): Set<UserId>? {
    val members = (state as? RoomMembersState.Ready)?.roomMembers?.takeIf { it.isNotEmpty() } ?: return null
    return members
        .filter { it.membership == RoomMembershipState.JOIN && SpiralAgentId.isLocalAgent(it.userId.value, ownUserId.value) }
        .mapTo(HashSet()) { it.userId }
}
