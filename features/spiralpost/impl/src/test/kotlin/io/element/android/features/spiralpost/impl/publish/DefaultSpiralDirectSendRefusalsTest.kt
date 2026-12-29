/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultSpiralDirectSendRefusalsTest {
    private val bob = UserId("@bob:server.org")
    private val devices = mapOf(bob to listOf(DeviceId("BOBPHONE")))
    private val ignored = mutableListOf<Map<UserId, List<DeviceId>>>()
    private val withdrawn = mutableListOf<List<UserId>>()

    private fun TestScope.room() = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(
                ignoreDeviceTrustResult = {
                    ignored += it
                    Result.success(Unit)
                },
                withdrawVerificationResult = {
                    withdrawn += it
                    Result.success(Unit)
                },
            ),
        ),
    )

    @Test
    fun `a verified user's unsigned devices are asked about on the sheet, set aside on send anyway, and sent again`() = runTest {
        val asked = mutableListOf<SpiralRawSendException>()
        var tries = 0
        val result = DefaultSpiralDirectSendRefusals().send(room(), { refusal, _ ->
            asked += refusal
            SpiralRefusalAnswer.SendAnyway
        }) {
            if (tries++ == 0) Result.failure(SpiralDirectSendException.InsecureDevices(devices)) else Result.success(Unit)
        }

        assertThat(result.isSuccess).isTrue()
        assertThat((asked.single() as SpiralRawSendException.InsecureDevices).devices).isEqualTo(devices)
        assertThat(ignored).containsExactly(devices)
        assertThat(tries).isEqualTo(2)
    }

    @Test
    fun `a new identity is asked about, and not now sends nothing more`() = runTest {
        var tries = 0
        val result = DefaultSpiralDirectSendRefusals().send(room(), { _, _ -> SpiralRefusalAnswer.NotNow }) {
            tries++
            Result.failure(SpiralDirectSendException.IdentityViolations(listOf(bob)))
        }

        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralSendNotNowException::class.java)
        assertThat(withdrawn).isEmpty()
        assertThat(tries).isEqualTo(1)
    }

    @Test
    fun `a sheet nobody saw, and any other failure, is the send's own failure, asked about never`() = runTest {
        val refusal = SpiralDirectSendException.IdentityViolations(listOf(bob))
        val notShown = DefaultSpiralDirectSendRefusals().send(room(), { _, _ -> SpiralRefusalAnswer.NotShown }) { Result.failure(refusal) }
        assertThat(notShown.exceptionOrNull()).isSameInstanceAs(refusal)

        var isAsked = false
        val unverified = SpiralDirectSendException.CrossVerificationRequired()
        val other = DefaultSpiralDirectSendRefusals().send(room(), { _, _ ->
            isAsked = true
            SpiralRefusalAnswer.SendAnyway
        }) { Result.failure(unverified) }
        assertThat(other.exceptionOrNull()).isSameInstanceAs(unverified)
        assertThat(isAsked).isFalse()
    }

    @Test
    fun `a refusal asked about three times is the send's failure`() = runTest {
        var tries = 0
        val result = DefaultSpiralDirectSendRefusals().send(room(), { _, _ -> SpiralRefusalAnswer.TryAgain }) {
            tries++
            Result.failure(SpiralDirectSendException.InsecureDevices(devices))
        }
        assertThat(result.exceptionOrNull()).isInstanceOf(SpiralDirectSendException.InsecureDevices::class.java)
        assertThat(tries).isEqualTo(4)
    }

    @Test
    fun `send anyway whose setting aside failed is that failure, sent no more`() = runTest {
        val notSetAside = IllegalStateException("not set aside")
        val room = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(events = FakeSpiralRoomEvents(ignoreDeviceTrustResult = { Result.failure(notSetAside) })),
        )
        var tries = 0
        val result = DefaultSpiralDirectSendRefusals().send(room, { _, _ -> SpiralRefusalAnswer.SendAnyway }) {
            tries++
            Result.failure(SpiralDirectSendException.InsecureDevices(devices))
        }
        assertThat(result.exceptionOrNull()).isSameInstanceAs(notSetAside)
        assertThat(tries).isEqualTo(1)
    }
}
