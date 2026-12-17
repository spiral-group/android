/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.services.appnavstate.api

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.JoinedRoom

/**
 * Holds the active rooms for a given session so they can be reused instead of instantiating new ones.
 *
 * AGENT-PLATFORM: each room is held by the chat flow that opened it, under the flow's node id (Appyx's `BuildContext.identifier`, which
 * survives a restore). One room can be open in two flows (by id, then through a link), each on its own instance; matched by room id,
 * one flow's Back took the other's room away and rooms nobody held were never destroyed. A restored flow takes back its own entry.
 */
interface ActiveRoomsHolder {
    /**
     * Adds a new held room for the chat flow [holderId]; a different room it held before is destroyed.
     */
    fun addRoom(holderId: String, room: JoinedRoom) // AGENT-PLATFORM: by flow, see above

    /**
     * Returns the last room added for the given [sessionId] or null if no room was added.
     */
    fun getActiveRoom(sessionId: SessionId): JoinedRoom?

    /**
     * Returns an active room associated to the given [sessionId], with the given [roomId], or null if none match.
     */
    fun getActiveRoomMatching(sessionId: SessionId, roomId: RoomId): JoinedRoom?

    /**
     * AGENT-PLATFORM: the room the chat flow [holderId] holds, which the flow takes back when it is restored after a recreation.
     */
    fun getHeldRoom(holderId: String): JoinedRoom?

    /**
     * Removes the room the chat flow [holderId] holds, and no other flow's.
     */
    fun removeRoom(holderId: String) // AGENT-PLATFORM: by flow, see above

    /**
     * Clears all the rooms for the given sessionId, destroying them.
     */
    fun clear(sessionId: SessionId)
}
