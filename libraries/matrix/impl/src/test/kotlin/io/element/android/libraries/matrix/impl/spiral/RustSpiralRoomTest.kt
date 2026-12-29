/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.sendLogDescription
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.RoomInfoListener
import org.matrix.rustcomponents.sdk.SpiralDirectSendException as RustSpiralDirectSendException
import org.matrix.rustcomponents.sdk.SpiralRingState as RustSpiralRingState

class RustSpiralRoomTest {
    @Test
    fun `the member hint is the SDK's room info, the ids as written, and its count`() = runTest {
        val info = aRustRoomInfo(serviceMembers = listOf("@assistant-me:server.org", "@bob:server.org"), activeServiceMembersCount = 2)
        val sut = RustSpiralRoom(FakeFfiRoom(roomInfo = info), testCoroutineDispatchers().io)
        assertThat(sut.memberHint().getOrThrow())
            .isEqualTo(SpiralMemberHint(serviceMembers = listOf("@assistant-me:server.org", "@bob:server.org"), activeServiceMembersCount = 2))
    }

    @Test
    fun `a room info that can't be read is a failure, never an empty hint`() = runTest {
        val sut = RustSpiralRoom(FakeFfiRoom(roomInfoLambda = { error("store closed") }), testCoroutineDispatchers().io)
        assertThat(sut.memberHint().isFailure).isTrue()
    }

    @Test
    fun `a ring's state is Rust's answer for its caller, its server time and its event`() = runTest {
        val asked = mutableListOf<Triple<String, ULong, String?>>()
        val answers = ArrayDeque(listOf(RustSpiralRingState.LIVE, RustSpiralRingState.ENDED, RustSpiralRingState.NOT_SYNCED_YET))
        val sut = RustSpiralRoom(
            FakeFfiRoom(spiralRingStateLambda = { caller, ts, event -> answers.removeFirst().also { asked += Triple(caller, ts, event) } }),
            testCoroutineDispatchers().io,
        )
        val ring = SpiralRtcRing(UserId("@mira:server.org"), 1_700_000_000_123, EventId("\$ring"))
        assertThat(List(3) { sut.ringState(ring).getOrThrow() })
            .containsExactly(SpiralRingState.LIVE, SpiralRingState.ENDED, SpiralRingState.NOT_SYNCED_YET)
            .inOrder()
        assertThat(asked.first()).isEqualTo(Triple("@mira:server.org", 1_700_000_000_123uL, "\$ring"))
    }

    @Test
    fun `a ring's state that can't be read is a failure, and a negative time is never sent`() = runTest {
        var isAsked = false
        val sut = RustSpiralRoom(FakeFfiRoom(spiralRingStateLambda = { _, _, _ ->
            isAsked = true
            error("store closed")
        }), testCoroutineDispatchers().io)
        assertThat(sut.ringState(SpiralRtcRing(UserId("@mira:server.org"), 1, EventId("\$ring"))).isFailure).isTrue()
        isAsked = false
        assertThat(sut.ringState(SpiralRtcRing(UserId("@mira:server.org"), -1, EventId("\$ring"))).isFailure).isTrue()
        assertThat(isAsked).isFalse()
    }

    @Test
    fun `a decline goes out directly, and each refusal comes back as its kind without the SDK's text`() = runTest {
        val declined = mutableListOf<String>()
        var refusal: Throwable? = null
        val sut = RustSpiralRoom(
            FakeFfiRoom(spiralDeclineCallLambda = { event -> refusal?.let { throw it } ?: declined.add(event) }),
            testCoroutineDispatchers().io,
        )
        assertThat(sut.declineCall(EventId("\$ring")).isSuccess).isTrue()
        assertThat(declined).containsExactly("\$ring")

        suspend fun failureOf(error: Throwable): Throwable? {
            refusal = error
            return sut.declineCall(EventId("\$ring")).exceptionOrNull()
        }
        val insecure = failureOf(RustSpiralDirectSendException.InsecureDevices(mapOf("@bob:server.org" to listOf("BOBPAD", "BOBPHONE"))))
        assertThat((insecure as SpiralDirectSendException.InsecureDevices).devices)
            .isEqualTo(mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPAD"), DeviceId("BOBPHONE"))))
        assertThat(insecure.cause).isNull()
        assertThat(failureOf(RustSpiralDirectSendException.IdentityViolations(listOf("@bob:server.org"))))
            .isInstanceOf(SpiralDirectSendException.IdentityViolations::class.java)
        assertThat(failureOf(RustSpiralDirectSendException.CrossVerificationRequired()))
            .isInstanceOf(SpiralDirectSendException.CrossVerificationRequired::class.java)
        val transient = failureOf(RustSpiralDirectSendException.Transient("timed out talking to @bob:server.org"))
        assertThat(transient).isInstanceOf(SpiralDirectSendException.Transient::class.java)
        assertThat(transient!!.message).doesNotContain("@bob")
        assertThat(failureOf(RustSpiralDirectSendException.Failed("M_FORBIDDEN", "@bob:server.org")))
            .isInstanceOf(SpiralDirectSendException.Failed::class.java)
        // Whatever else the SDK throws is final, not worth a try again
        assertThat(failureOf(IllegalStateException("panic"))).isInstanceOf(SpiralDirectSendException.Failed::class.java)
    }

    @Test
    fun `a direct send's log names its kind and counts, never a user or a device`() {
        val bob = UserId("@bob:server.org")
        val carol = UserId("@carol:server.org")
        val pad = DeviceId("BOBPAD")
        val insecure = SpiralDirectSendException.InsecureDevices(mapOf(bob to listOf(pad, pad), carol to listOf(pad)))
        assertThat(insecure.logDescription).isEqualTo("InsecureDevices(users=2, devices=3)")
        assertThat(SpiralDirectSendException.IdentityViolations(listOf(bob, carol)).logDescription).isEqualTo("IdentityViolations(users=2)")
        val all = listOf(
            insecure,
            SpiralDirectSendException.IdentityViolations(listOf(bob)),
            SpiralDirectSendException.CrossVerificationRequired(),
            SpiralDirectSendException.Transient(),
            SpiralDirectSendException.Failed(),
        )
        all.forEach { failure ->
            assertThat(failure.logDescription).doesNotContain("@")
            assertThat(failure.logDescription).doesNotContain("BOBPAD")
            assertThat(failure.message).doesNotContain("@")
        }
    }

    @Test
    fun `a raw send's refusal in a log names its kind and counts, never a user or a device`() {
        val bob = UserId("@bob:server.org")
        val pad = DeviceId("BOBPAD")
        val refusals = listOf(
            SpiralRawSendException.InsecureDevices(mapOf(bob to listOf(pad, pad))),
            SpiralRawSendException.IdentityViolations(listOf(bob)),
            SpiralRawSendException.CrossVerificationRequired(),
            SpiralRawSendException.MaybeSent(),
            SpiralRawSendException.Other("refused for @bob:server.org", "BOBPAD"),
        )
        assertThat(refusals.map { it.sendLogDescription })
            .containsExactly("InsecureDevices(users=1, devices=2)", "IdentityViolations(users=1)", "CrossVerificationRequired", "MaybeSent", "Other")
            .inOrder()
        assertThat(IllegalStateException("@bob:server.org").sendLogDescription).isEqualTo("IllegalStateException")
    }

    @Test
    fun `every room-info update the SDK sends is a tick, an equal one too`() = runTest {
        var listener: RoomInfoListener? = null
        val sut = RustSpiralRoom(FakeFfiRoom(roomInfoListenerTaker = { listener = it }), testCoroutineDispatchers().io)
        val ticks = mutableListOf<Unit>()
        backgroundScope.launch { sut.roomInfoUpdates.collect { ticks += it } }
        runCurrent()
        // Followed from here on: whatever a reader read before is read again
        assertThat(ticks).hasSize(1)
        val info = aRustRoomInfo()
        listener!!.call(info)
        listener!!.call(info)
        runCurrent()
        assertThat(ticks).hasSize(3)
    }
}
