/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The catalogue's Send goes out as a draft's does (I7 § 2.4): raw, as `m.room.message`, a verified user's refusal put to the sheet. */
class DefaultSpiralRefusalSendsTest {
    private val refusal = SpiralRawSendException.InsecureDevices(mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPHONE"))))
    private val sent = mutableListOf<Pair<String, String>>()

    @Test
    fun `the content goes out raw as a room message`() = runTest {
        val room = room { type, content ->
            sent += type to content
            Result.success(EventId("\$post"))
        }

        val result = DefaultSpiralRefusalSends().rawSend(room, { _, _ -> error("not asked") }).send("{\"msgtype\":\"m.text\"}")

        assertThat(result.getOrNull()).isEqualTo(EventId("\$post"))
        assertThat(sent).containsExactly("m.room.message" to "{\"msgtype\":\"m.text\"}")
    }

    @Test
    fun `not now on the sheet fails the send as not now, and nothing more goes`() = runTest {
        val room = room { type, content ->
            sent += type to content
            Result.failure(refusal)
        }
        val sheet = SpiralSendRefusalSheet { _, _ -> SpiralRefusalAnswer.NotNow }

        val result = DefaultSpiralRefusalSends().rawSend(room, sheet).send("{}")

        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralSendNotNowException::class.java)
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `a refusal the sheet couldn't show fails with the refusal`() = runTest {
        val room = room { _, _ -> Result.failure(refusal) }
        val sheet = SpiralSendRefusalSheet { _, _ -> SpiralRefusalAnswer.NotShown }

        val result = DefaultSpiralRefusalSends().rawSend(room, sheet).send("{}")

        assertThat(result.exceptionOrNull()).isNotInstanceOf(SpiralSendNotNowException::class.java)
        assertThat(result.isFailure).isTrue()
    }

    private fun TestScope.room(send: (String, String) -> Result<EventId>) = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        spiral = FakeSpiralRoom(events = FakeSpiralRoomEvents(sendRawResult = { type, content, _ -> send(type, content) })),
    )
}
