/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMembersState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The chat a tool's screens work on (G3): its id, and the person's own copy of the room while they are in it. The chat's own tools open
 * over a joined room; the agent's page opens the kinds and the form on any chat its agent is in, a visitor's DM too (iOS the same), where
 * this device holds nothing of the room: [joined] stays `null`, a tool's people are named by their ids and nobody can be picked. The
 * agent's page looks the room up after its screens open, so [joined] may come a moment later; [isLookedUp] says when it is known.
 */
class ToolsRoom(val roomId: RoomId, val joined: StateFlow<BaseRoom?>, val isLookedUp: StateFlow<Boolean>) : NodeInputs {
    /** The room's members as far as they were read; [RoomMembersState.Unknown] without the room. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val members: Flow<RoomMembersState> = joined.flatMapLatest { it?.membersStateFlow ?: flowOf(RoomMembersState.Unknown) }

    /** What [members] holds now: a screen starts from it, so the chat's own tools draw their members in the first frame, as before. */
    val currentMembers: RoomMembersState get() = joined.value?.membersStateFlow?.value ?: RoomMembersState.Unknown

    /**
     * The members a screen may name people by, once they are known: `null` until the room was looked up and, in a chat the person is
     * in, its members were read once (a members read that failed is known too: its people are named by their ids). In a chat the person
     * isn't in, [RoomMembersState.Unknown]: nobody to name, ids it is. A screen that names people waits for it, so an id never shows
     * for a moment before the name.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val knownMembers: Flow<RoomMembersState?> = isLookedUp.flatMapLatest { looked ->
        if (!looked) return@flatMapLatest flowOf(null)
        joined.flatMapLatest { room -> room?.membersStateFlow?.map(::known) ?: flowOf(RoomMembersState.Unknown) }
    }

    /** What [knownMembers] holds now: the chat's own tools, whose members were read, name them in the first frame. */
    val currentKnownMembers: RoomMembersState?
        get() {
            if (!isLookedUp.value) return null
            val room = joined.value ?: return RoomMembersState.Unknown
            return known(room.membersStateFlow.value)
        }

    companion object {
        /** The chat's own tools, over the room the person is in. */
        fun of(room: BaseRoom) = ToolsRoom(room.roomId, MutableStateFlow(room), MutableStateFlow(true))
    }
}

/**
 * A joined room's members as far as they name anyone: none read yet is not known. The SDK's fetcher starts its read with an empty
 * pending list, never with none, and a joined room holds the person at least: an empty list is nobody read yet.
 */
private fun known(state: RoomMembersState): RoomMembersState? = when (state) {
    RoomMembersState.Unknown -> null
    is RoomMembersState.Pending -> state.takeUnless { it.prevRoomMembers.isNullOrEmpty() }
    is RoomMembersState.Ready,
    is RoomMembersState.Error -> state
}
