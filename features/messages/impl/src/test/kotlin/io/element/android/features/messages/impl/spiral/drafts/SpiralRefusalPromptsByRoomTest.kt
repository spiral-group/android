/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralRefusalPromptsByRoomTest {
    private val room = FakeBaseRoom(userDisplayNameResult = { Result.success("Bob") })

    @Test
    fun `a room's graph made again finds the question a send is waiting on, and its answer reaches the send`() = runTest {
        val byRoom = SpiralRefusalPromptsByRoom(FakeSpiralElapsedClock())
        // The room's screens, before a font-size change
        val before = byRoom.of(room)
        before.screenCame()
        val answer = async { before.ask(SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org"))), room) }
        advanceTimeBy(1)
        runCurrent()
        before.prompt.value?.let(before::appeared)
        before.screenWent(isRecreated = true)

        // The same room, its graph made again
        val after = byRoom.of(room)
        after.screenCame()
        assertThat(after.prompt.value).isNotNull()
        after.answer(SpiralRefusalAnswer.SendAnyway)
        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.SendAnyway)
    }

    @Test
    fun `another room has a sheet of its own`() {
        val byRoom = SpiralRefusalPromptsByRoom(FakeSpiralElapsedClock())
        assertThat(byRoom.of(FakeBaseRoom(roomId = RoomId("!other:server.org")))).isNotSameInstanceAs(byRoom.of(room))
        assertThat(byRoom.of(room)).isSameInstanceAs(byRoom.of(room))
    }
}
