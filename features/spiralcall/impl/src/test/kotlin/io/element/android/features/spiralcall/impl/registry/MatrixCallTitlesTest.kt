/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Whom the question before a second call names: as the call's own screen would. */
class MatrixCallTitlesTest {
    private suspend fun titleOf(info: RoomInfo): String? {
        val room = FakeBaseRoom(initialRoomInfo = info, spiral = FakeSpiralRoom(memberHintResult = { Result.failure(AN_EXCEPTION) }))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        return titles(FakeMatrixClientProvider { Result.success(client) }).of(A_SESSION_ID, A_ROOM_ID).also { room.assertDestroyed() }
    }

    private fun titles(provider: FakeMatrixClientProvider) = MatrixCallTitles(provider, { FakeSpiralCallTranslation() }, FakeOwnAgents())

    @Test
    fun `a direct chat is its other person, a group its name`() = runTest {
        val olena = MatrixUser(A_USER_ID_2, "Olena")
        val me = MatrixUser(A_SESSION_ID, "Me")
        assertThat(titleOf(aRoomInfo(isDm = true, name = "Our chat", heroes = listOf(me, olena)))).isEqualTo("Olena")
        assertThat(titleOf(aRoomInfo(isDm = true, name = null, heroes = listOf(MatrixUser(A_USER_ID_2))))).isEqualTo(A_USER_ID_2.value)
        assertThat(titleOf(aRoomInfo(isDm = false, name = "Design", heroes = listOf(olena)))).isEqualTo("Design")
        assertThat(titleOf(aRoomInfo(isDm = false, name = null, heroes = listOf(olena)))).isNull()
    }

    @Test
    fun `an account or a chat that can't be read names nobody, and throws nothing`() = runTest {
        assertThat(titles(FakeMatrixClientProvider { Result.failure(AN_EXCEPTION) }).of(A_SESSION_ID, A_ROOM_ID)).isNull()
        assertThat(titles(FakeMatrixClientProvider { throw AN_EXCEPTION }).of(A_SESSION_ID, A_ROOM_ID)).isNull()
    }
}
