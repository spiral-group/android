/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.content.Intent
import android.telecom.TelecomManager
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** T3 (§ 3, Q4 (a)): a redial from the call log starts the kept call at once, or explains why it can't; nothing else is a redial. */
class CallBackTest {
    private val me = SessionId("@me:spiral.md")
    private val room = RoomId("!dm:spiral.md")
    private val uuid = "1775075f-0b6c-4c84-9e33-0f2c7f1f6a10"
    private val target = CallBackTarget(me, room, CallMedia.VIDEO)
    private val table = FakeCallBackTable().apply { calls[uuid] = target }
    private val rooms = FakeCallBackRooms()

    private suspend fun callBack(action: String? = TelecomManager.ACTION_CALL_BACK, id: String? = uuid) = callBackOf(action, id, table, rooms)

    @Test
    fun `a kept call in a room the account is in starts again, with its media`() = runTest {
        assertThat(callBack()).isEqualTo(CallBack.Start(target))
    }

    @Test
    fun `any other action is refused, whatever it carries`() = runTest {
        listOf(null, Intent.ACTION_VIEW, Intent.ACTION_CALL, Intent.ACTION_MAIN, "android.telecom.action.CALL_BACK ").forEach { action ->
            assertThat(callBack(action = action)).isEqualTo(CallBack.Refused)
        }
        assertThat(rooms.asked).isEmpty()
    }

    @Test
    fun `no UUID, or something else in its place, is a call we don't know`() = runTest {
        listOf(null, "", "not-a-uuid", "../$uuid", "$uuid\n", "@olena:spiral.md").forEach { id ->
            assertThat(callBack(id = id)).isEqualTo(CallBack.Explain(CallBackMessage.UNKNOWN_CALL))
        }
        assertThat(rooms.asked).isEmpty()
    }

    @Test
    fun `an unknown UUID, or a table that can't be read, starts nothing`() = runTest {
        assertThat(callBack(id = "2775075f-0b6c-4c84-9e33-0f2c7f1f6a10")).isEqualTo(CallBack.Explain(CallBackMessage.UNKNOWN_CALL))
        table.readFailure = IllegalStateException()
        assertThat(callBack()).isEqualTo(CallBack.Explain(CallBackMessage.UNKNOWN_CALL))
    }

    @Test
    fun `a signed-out account starts nothing, and its kept calls go`() = runTest {
        rooms.isSignedIn = false
        assertThat(callBack()).isEqualTo(CallBack.Explain(CallBackMessage.SIGNED_OUT))
        assertThat(table.clearedSessions).containsExactly(me)
        assertThat(table.calls).isEmpty()
    }

    @Test
    fun `a room the person left starts nothing`() = runTest {
        rooms.isJoined = false
        assertThat(callBack()).isEqualTo(CallBack.Explain(CallBackMessage.CHAT_LEFT))
    }

    @Test
    fun `an account that doesn't open starts nothing`() = runTest {
        rooms.isJoined = null
        assertThat(callBack()).isEqualTo(CallBack.Explain(CallBackMessage.UNKNOWN_CALL))
    }
}

class FakeCallBackRooms : CallBackRooms {
    var isSignedIn = true
    var isJoined: Boolean? = true
    val asked = mutableListOf<RoomId?>()

    override suspend fun isSignedIn(sessionId: SessionId): Boolean {
        asked += null
        return isSignedIn
    }

    override suspend fun isJoined(sessionId: SessionId, roomId: RoomId): Boolean? {
        asked += roomId
        return isJoined
    }
}
