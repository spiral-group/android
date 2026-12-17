/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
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

class SpiralRefusalSendTest {
    private val devices = mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPHONE")))
    private val ignored = mutableListOf<Map<UserId, List<DeviceId>>>()

    private fun TestScope.room(ignore: () -> Result<Unit> = { Result.success(Unit) }) = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(
                ignoreDeviceTrustResult = {
                    ignored += it
                    ignore()
                },
            ),
        ),
    )

    @Test
    fun `send anyway trusts the devices and sends again`() = runTest {
        var tries = 0
        val sent = sendThroughRefusals(room(), { _, _ -> SpiralRefusalAnswer.SendAnyway }) {
            if (tries++ == 0) Result.failure(SpiralRawSendException.InsecureDevices(devices)) else Result.success(EventId("\$e"))
        }

        assertThat(sent).isEqualTo(SpiralSent.Sent(EventId("\$e")))
        assertThat(ignored).containsExactly(devices)
    }

    @Test
    fun `try again sends again as it is`() = runTest {
        var tries = 0
        val sent = sendThroughRefusals(room(), { _, _ -> SpiralRefusalAnswer.TryAgain }) {
            if (tries++ == 0) Result.failure(SpiralRawSendException.InsecureDevices(devices)) else Result.success(EventId("\$e"))
        }

        assertThat(sent).isEqualTo(SpiralSent.Sent(EventId("\$e")))
        assertThat(ignored).isEmpty()
    }

    @Test
    fun `a refusal the sheet can't answer, or no sheet, is the failure`() = runTest {
        val other = SpiralRawSendException.CrossVerificationRequired()
        var asked = 0

        val sheet = SpiralSendRefusalSheet { _, _ ->
            asked++
            SpiralRefusalAnswer.SendAnyway
        }
        assertThat(sendThroughRefusals(room(), sheet) { Result.failure(other) }).isEqualTo(SpiralSent.Failed(other))
        val refusal = SpiralRawSendException.InsecureDevices(devices)
        assertThat(sendThroughRefusals(room(), null) { Result.failure(refusal) }).isEqualTo(SpiralSent.Failed(refusal))
        assertThat(asked).isEqualTo(0)
    }

    @Test
    fun `the sheet is asked at most three times for one send`() = runTest {
        var asked = 0
        val refusal = SpiralRawSendException.InsecureDevices(devices)

        val sent = sendThroughRefusals(room(), { _, _ ->
            asked++
            SpiralRefusalAnswer.TryAgain
        }) { Result.failure(refusal) }

        assertThat(sent).isEqualTo(SpiralSent.Failed(refusal))
        assertThat(asked).isEqualTo(3)
    }

    @Test
    fun `a trust that can't be resolved is the failure, and nothing is sent again`() = runTest {
        val broken = IllegalStateException("offline")
        var tries = 0

        val sent = sendThroughRefusals(room { Result.failure(broken) }, { _, _ -> SpiralRefusalAnswer.SendAnyway }) {
            tries++
            Result.failure(SpiralRawSendException.InsecureDevices(devices))
        }

        assertThat(sent).isEqualTo(SpiralSent.Failed(broken))
        assertThat(tries).isEqualTo(1)
    }

    @Test
    fun `two members refused are asked one at a time, each resolved alone, and sent after the last`() = runTest {
        val bob = UserId("@bob:server.org")
        val carol = UserId("@carol:server.org")
        val withdrawn = mutableListOf<List<UserId>>()
        val asked = mutableListOf<List<UserId>>()
        val room = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(events = FakeSpiralRoomEvents(withdrawVerificationResult = {
                withdrawn += it
                Result.success(Unit)
            })),
        )
        var tries = 0
        val sent = sendThroughRefusals(room, { refusal, _ ->
            asked += (refusal as SpiralRawSendException.IdentityViolations).userIds
            SpiralRefusalAnswer.SendAnyway
        }) {
            if (tries++ == 0) Result.failure(SpiralRawSendException.IdentityViolations(listOf(bob, carol))) else Result.success(EventId("\$e"))
        }

        assertThat(sent).isEqualTo(SpiralSent.Sent(EventId("\$e")))
        assertThat(asked).containsExactly(listOf(bob), listOf(carol)).inOrder()
        assertThat(withdrawn).containsExactly(listOf(bob), listOf(carol)).inOrder()
        assertThat(tries).isEqualTo(2)
    }

    @Test
    fun `not now at the second member resolves nothing more and sends nothing`() = runTest {
        val carol = UserId("@carol:server.org")
        val both = devices + (carol to listOf(DeviceId("CAROLPAD")))
        var tries = 0
        var asks = 0
        val sent = sendThroughRefusals(room(), { _, _ ->
            if (asks++ == 0) SpiralRefusalAnswer.SendAnyway else SpiralRefusalAnswer.NotNow
        }) {
            tries++
            Result.failure(SpiralRawSendException.InsecureDevices(both))
        }

        assertThat(sent).isEqualTo(SpiralSent.NotNow)
        // Bob's devices only: Carol's were never trusted
        assertThat(ignored).containsExactly(devices)
        assertThat(tries).isEqualTo(1)
    }

    @Test
    fun `a refusal that names no user fails the send, and nobody is asked`() = runTest {
        for (refusal in listOf(SpiralRawSendException.InsecureDevices(emptyMap()), SpiralRawSendException.IdentityViolations(emptyList()))) {
            var asked = 0
            val sent = sendThroughRefusals(room(), { _, _ ->
                asked++
                SpiralRefusalAnswer.SendAnyway
            }) { Result.failure(refusal) }

            assertThat(sent).isEqualTo(SpiralSent.Failed(refusal))
            assertThat(asked).isEqualTo(0)
        }
    }

    @Test
    fun `a sheet that couldn't be shown fails the send, never a quiet not now, and sets nobody aside`() = runTest {
        val refusal = SpiralRawSendException.InsecureDevices(devices)
        var tries = 0
        val sent = sendThroughRefusals(room(), { _, _ -> SpiralRefusalAnswer.NotShown }) {
            tries++
            Result.failure(refusal)
        }

        assertThat(sent).isEqualTo(SpiralSent.Failed(refusal))
        assertThat(ignored).isEmpty()
        assertThat(tries).isEqualTo(1)
    }

    @Test
    fun `a sheet not shown at the second member fails the send, the first one's agreement kept`() = runTest {
        val carol = UserId("@carol:server.org")
        val refusal = SpiralRawSendException.InsecureDevices(devices + (carol to listOf(DeviceId("CAROLPAD"))))
        var asks = 0
        val sent = sendThroughRefusals(room(), { _, _ ->
            if (asks++ == 0) SpiralRefusalAnswer.SendAnyway else SpiralRefusalAnswer.NotShown
        }) { Result.failure(refusal) }

        assertThat(sent).isEqualTo(SpiralSent.Failed(refusal))
        assertThat(ignored).containsExactly(devices)
    }
}
