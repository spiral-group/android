/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

// AGENT-PLATFORM: rooms are held by the chat flow, under its id (see ActiveRoomsHolder); every method of this file changed for it.

package io.element.android.services.appnavstate.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.services.appnavstate.api.ActiveRoomsHolder
import java.util.Collections
import java.util.IdentityHashMap

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultActiveRoomsHolder : ActiveRoomsHolder {
    // Held by the chat flow's id, in the order they were added
    private val rooms = LinkedHashMap<String, JoinedRoom>()

    override fun addRoom(holderId: String, room: JoinedRoom) {
        val replaced = synchronized(rooms) { rooms.put(holderId, room) }
        // A room no flow holds any more would never be destroyed
        if (replaced != null && replaced !== room && !isHeld(replaced)) replaced.destroy()
    }

    override fun getActiveRoom(sessionId: SessionId): JoinedRoom? {
        return synchronized(rooms) { rooms.values.lastOrNull { it.sessionId == sessionId } }
    }

    override fun getActiveRoomMatching(sessionId: SessionId, roomId: RoomId): JoinedRoom? {
        return synchronized(rooms) { rooms.values.find { it.sessionId == sessionId && it.roomId == roomId } }
    }

    override fun getHeldRoom(holderId: String): JoinedRoom? {
        return synchronized(rooms) { rooms[holderId] }
    }

    override fun removeRoom(holderId: String) {
        synchronized(rooms) { rooms.remove(holderId) }
    }

    override fun clear(sessionId: SessionId) {
        val activeRooms = synchronized(rooms) {
            rooms.values.filter { it.sessionId == sessionId }.also { rooms.values.removeAll { it.sessionId == sessionId } }
        }
        // One instance can be held by two flows (Home hands its own over); it is destroyed once
        for (room in Collections.newSetFromMap(IdentityHashMap<JoinedRoom, Boolean>()).apply { addAll(activeRooms) }) {
            // Destroy the room to reset the live timelines
            room.destroy()
        }
    }

    private fun isHeld(room: JoinedRoom) = synchronized(rooms) { rooms.values.any { it === room } }
}
