/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.services.appnavstate.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import org.junit.Test

/**
 * Each room is held by the chat flow that opened it, under the flow's id. One room can be open in two flows (by id, then through a
 * link), each on its own instance: a flow takes back and removes only its own entry, and a session's rooms go with the session.
 */
class DefaultActiveRoomsHolderTest {
    @Test
    fun `two flows of one room each hold their own instance, and one flow's removal leaves the other's`() {
        val holder = DefaultActiveRoomsHolder()
        val first = aRoom()
        val second = aRoom()
        holder.addRoom("first", first)
        holder.addRoom("second", second)
        assertThat(holder.getHeldRoom("first")).isSameInstanceAs(first)
        assertThat(holder.getHeldRoom("second")).isSameInstanceAs(second)

        holder.removeRoom("second")

        assertThat(holder.getHeldRoom("second")).isNull()
        assertThat(holder.getHeldRoom("first")).isSameInstanceAs(first)
        assertThat(holder.getActiveRoomMatching(A_SESSION_ID, A_ROOM_ID)).isSameInstanceAs(first)
    }

    @Test
    fun `clear destroys a session's rooms, an instance two flows hold once, and leaves another session's`() {
        val holder = DefaultActiveRoomsHolder()
        var destroyed = 0
        val shared = object : JoinedRoom by aRoom() {
            override fun destroy() {
                destroyed++
            }
        }
        holder.addRoom("a flow", shared)
        holder.addRoom("another flow", shared)
        holder.addRoom("another account's flow", aRoom(FakeBaseRoom(sessionId = A_SESSION_ID_2)))

        holder.clear(A_SESSION_ID)

        assertThat(destroyed).isEqualTo(1)
        assertThat(holder.getActiveRoom(A_SESSION_ID)).isNull()
        assertThat(holder.getHeldRoom("a flow")).isNull()
        assertThat(holder.getHeldRoom("another account's flow")).isNotNull()
    }

    @Test
    fun `a flow given another room lets the one it held go, destroyed`() {
        val holder = DefaultActiveRoomsHolder()
        val oldBase = FakeBaseRoom()
        holder.addRoom("a flow", aRoom(oldBase))
        val newer = aRoom()

        holder.addRoom("a flow", newer)

        oldBase.assertDestroyed()
        assertThat(holder.getHeldRoom("a flow")).isSameInstanceAs(newer)
    }

    @Test
    fun `the active room is the one added last`() {
        val holder = DefaultActiveRoomsHolder()
        val last = aRoom()
        holder.addRoom("first", aRoom())
        holder.addRoom("last", last)
        assertThat(holder.getActiveRoom(A_SESSION_ID)).isSameInstanceAs(last)
    }

    private fun aRoom(baseRoom: FakeBaseRoom = FakeBaseRoom()) = FakeJoinedRoom(baseRoom = baseRoom)
}
