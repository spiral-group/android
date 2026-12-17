/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.services.appnavstate.test

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.services.appnavstate.api.ActiveRoomsHolder

class FakeActiveRoomsHolder : ActiveRoomsHolder {
    private val rooms = mutableMapOf<String, JoinedRoom>() // AGENT-PLATFORM: by flow, as the app's holder

    override fun addRoom(holderId: String, room: JoinedRoom) {
        rooms[holderId] = room
    }

    override fun getActiveRoom(sessionId: SessionId): JoinedRoom? {
        return rooms.values.lastOrNull()
    }

    override fun getActiveRoomMatching(sessionId: SessionId, roomId: RoomId): JoinedRoom? {
        return null
    }

    override fun getHeldRoom(holderId: String): JoinedRoom? = rooms[holderId] // AGENT-PLATFORM: the same

    override fun removeRoom(holderId: String) { // AGENT-PLATFORM: the same
        rooms.remove(holderId)
    }

    override fun clear(sessionId: SessionId) {
    }
}
