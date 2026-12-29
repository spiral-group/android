/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.HoldCause
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.impl.language.CallLanguage
import io.element.android.features.spiralcall.impl.language.aCallLanguage
import io.element.android.features.spiralcall.impl.transport.LinkState
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportException
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcLeaveReason
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import io.element.android.libraries.matrix.test.spiral.calls.aCallLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** K1–K3 § 6.8 K3-2: the session over fakes, by subject, after iOS `NativeCallSessionTests`. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallSessionTest {
    // region Start

    @Test
    fun `an outgoing 1-1 rings before the transport is up, and connects when the peer is there`() = runTest {
        val call = call(direct())
        call.rtc.credentials = {
            delay(5_000)
            Result.success(FakeSpiralRtcSession.CREDENTIALS)
        }
        call.session.start()
        runCurrent()

        assertThat(call.rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
        assertThat(call.state).isEqualTo(CallState.RINGING)
        assertThat(call.log.entries).contains("tone:${CallTone.RINGBACK}")
        assertThat(call.log.entries).doesNotContain("connect")

        advanceTimeBy(6_000)
        val answeredAt = currentTime
        call.peerJoins()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.log.entries.last()).isEqualTo("tone:${CallTone.CONNECTED}")
        assertThat(call.session.state.value.connectedAtMs).isEqualTo(answeredAt)
        assertThat(call.log.entries).containsAtLeast("claim", "join", "credentials", "connect", "microphone:true").inOrder()
    }

    @Test
    fun `hang-up during the join stops the start cold`() = runTest {
        val call = call(direct())
        val join = CompletableDeferred<Result<Unit>>()
        call.rtc.join = { join.await() }
        call.session.start()
        runCurrent()

        call.session.hangUp()
        advanceTimeBy(1_000)
        join.complete(Result.success(Unit))
        advanceUntilIdle()

        // Rust's join answers success after the hang-up without having joined: nothing rings, nothing is left
        assertThat(call.log.entries).containsNoneOf("credentials", "connect", "leave", "tone:${CallTone.RINGBACK}")
        // The session's close undoes a join still under way
        assertThat(call.log.entries).contains("close")
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.UserHungUp)
        assertThat(call.state).isEqualTo(CallState.ENDED)
    }

    @Test
    fun `hang-up during the connect doesn't resurrect the call, and the late connection is put back`() = runTest {
        val call = call(direct())
        call.transport.connect = { delay(3_000) }
        call.session.start()
        advanceTimeBy(1_000)

        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.state).isEqualTo(CallState.ENDED)
        assertThat(call.log.entries).doesNotContain("microphone:true")
        // Landed after the hang-up: disconnected where it landed, and only then freed
        assertThat(call.log.entries).containsAtLeast("connected", "disconnect", "release").inOrder()
    }

    @Test
    fun `a connect that lands after its deadline is disconnected, and the call could not connect`() = runTest {
        val call = call(direct(hasRoomCall = true))
        call.transport.connect = { delay(20_000) }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
        assertThat(call.log.entries).containsAtLeast("connected", "disconnect", "release").inOrder()
        assertThat(call.log.entries).doesNotContain("microphone:true")
    }

    @Test
    fun `hang-up during the microphone publish never starts the camera`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.transport.setMicrophone = { delay(3_000) }
        call.session.start()
        advanceTimeBy(1_000)

        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.log.entries).doesNotContain("camera:true")
        assertThat(call.state).isEqualTo(CallState.ENDED)
    }

    @Test
    fun `a closed SFU room is joined once more with fresh credentials, the ring not repeated`() = runTest {
        val call = call(direct())
        var tries = 0
        call.transport.connect = { if (tries++ == 0) throw TransportException.RoomNotFound("not_found") }
        call.session.start()
        advanceTimeBy(5_000)

        assertThat(call.log.count("credentials")).isEqualTo(2)
        assertThat(call.log.count("connect")).isEqualTo(2)
        assertThat(call.rtc.joins).hasSize(1)
        assertThat(call.state).isEqualTo(CallState.RINGING)
    }

    @Test
    fun `a second closed room fails the call`() = runTest {
        val call = call(direct())
        call.transport.connect = { throw TransportException.RoomNotFound("not_found") }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.log.count("connect")).isEqualTo(2)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
    }

    @Test
    fun `other connect failures aren't tried again`() = runTest {
        val call = call(direct())
        call.transport.connect = { throw TransportException.ConnectionFailed("connect_401") }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.log.count("connect")).isEqualTo(1)
        assertThat(call.log.count("credentials")).isEqualTo(1)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
    }

    @Test
    fun `hang-up while the retry fetches its token stops it`() = runTest {
        val call = call(direct())
        call.transport.connect = { throw TransportException.RoomNotFound("not_found") }
        var fetches = 0
        call.rtc.credentials = {
            if (fetches++ == 1) delay(5_000)
            Result.success(FakeSpiralRtcSession.CREDENTIALS)
        }
        call.session.start()
        advanceTimeBy(1_000)

        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.log.count("connect")).isEqualTo(1)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.UserHungUp)
    }

    @Test
    fun `a join that doesn't land fails the call could-not-join, quietly`() = runTest {
        val call = call(direct())
        call.rtc.join = { Result.failure(IllegalStateException("no")) }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_JOIN))
        assertThat(call.log.entries.filter { it.startsWith("tone:") }).isEmpty()
    }

    @Test
    fun `a group ring whose members can't be read fails as a connection failure, with nothing joined to leave`() = runTest {
        // The SDK reads a ring's members before it publishes the membership, bounded; a failed read fails the join and sends nothing
        val call = call(group().copy(hasRoomCall = false))
        val states = mutableListOf<CallState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { call.session.state.collect { states += it.state } }
        call.rtc.join = { Result.failure(SpiralRtcJoinException.MembersUnavailable()) }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.state).isEqualTo(CallState.ENDED)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
        assertThat(states).doesNotContain(CallState.RINGING)
        assertThat(call.rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
        assertThat(call.log.entries).containsAtLeast("close", "audio-release").inOrder()
        assertThat(call.log.entries).containsNoneOf("credentials", "connect", "leave")
        assertThat(call.log.entries.filter { it.startsWith("tone:") }).isEmpty()
    }

    @Test
    fun `a ring refused over a verified person keeps the one the SDK named, and has nothing to leave`() = runTest {
        val call = call(group().copy(hasRoomCall = false))
        val devices = listOf(DeviceId("A1"), DeviceId("A2"))
        call.rtc.join = { Result.failure(SpiralRtcJoinException.RingRefused(UserId("@ann:spiral.md"), insecureDevices = devices)) }
        call.session.start()
        advanceUntilIdle()

        val state = call.session.state.value
        assertThat(state.end).isEqualTo(CallEnd.Failed(CallFailure.RING_REFUSED))
        assertThat(state.ringRefusal).isEqualTo(RingRefusal(UserId("@ann:spiral.md"), listOf(DeviceId("A1"), DeviceId("A2"))))
        assertThat(call.log.entries).containsNoneOf("credentials", "connect", "leave")
    }

    @Test
    fun `a ring refused over a reset identity says so by naming no devices`() = runTest {
        val call = call(direct())
        call.rtc.join = { Result.failure(SpiralRtcJoinException.RingRefused(UserId("@ann:spiral.md"), insecureDevices = null)) }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.ringRefusal).isEqualTo(RingRefusal(UserId("@ann:spiral.md"), insecureDevices = null))
    }

    @Test
    fun `a ring whose keys weren't shared says that`() = runTest {
        val call = call(direct())
        call.rtc.join = { Result.failure(SpiralRtcJoinException.RingKeysNotShared()) }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED))
        assertThat(call.session.state.value.ringRefusal).isNull()
    }

    @Test
    fun `a join the SDK's own bound timed out fails as a connection failure, with nothing to leave`() = runTest {
        val call = call(direct())
        call.rtc.join = { Result.failure(SpiralRtcJoinException.TimedOut()) }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
        assertThat(call.log.entries).containsNoneOf("credentials", "connect", "leave")
    }

    @Test
    fun `a starter whose join times out is torn down within its bound with the starter's words, a leave that never answers blocking nothing`() =
        runTest {
            // Rust's own bound (20 s on a network that never answers): nothing published, nothing to leave
            val timedOut = call(direct())
            timedOut.rtc.join = {
                delay(20_000)
                Result.failure(SpiralRtcJoinException.TimedOut())
            }
            timedOut.rtc.leave = { awaitCancellation() }
            timedOut.session.start()
            advanceTimeBy(20_001)
            runCurrent()
            assertThat(timedOut.state).isEqualTo(CallState.ENDED)
            assertThat(timedOut.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
            assertThat(timedOut.log.entries).containsAtLeast("close", "audio-release").inOrder()

            // The outer ceiling (40 s): a leave is owed, and one that never answers is given up at its own bound (4 s)
            val cutOff = call(direct())
            cutOff.rtc.join = { awaitCancellation() }
            cutOff.rtc.leave = { awaitCancellation() }
            cutOff.session.start()
            advanceTimeBy(40_000 + 4_001)
            runCurrent()
            assertThat(cutOff.state).isEqualTo(CallState.ENDED)
            assertThat(cutOff.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
            assertThat(cutOff.log.entries).containsAtLeast("leave", "close", "audio-release").inOrder()
        }

    @Test
    fun `a person answering or joining a running call who can't reach it is told they couldn't join, not that it didn't start`() = runTest {
        val answering = call(direct(hasRoomCall = true).copy(isAnswer = true))
        // Someone else is in the room's call: joining it, not starting one
        val joining = call(group()).also {
            it.rtc.memberships = { Result.success(listOf(OWN_MEMBERSHIP, membership("@bob:spiral.test", "PHONE"))) }
            it.startRings = { _, _ -> false }
        }
        for (call in listOf(answering, joining)) {
            call.rtc.join = { Result.failure(SpiralRtcJoinException.MembersUnavailable()) }
            call.session.start()
            advanceUntilIdle()
            assertThat(call.rtc.joins.single().notificationType).isNull()
            assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_JOIN))
        }
    }

    @Test
    fun `a joiner the SDK never answers is cut off at 40 s and told they couldn't join`() = runTest {
        val call = call(direct(hasRoomCall = true).copy(isAnswer = true))
        call.rtc.join = { awaitCancellation() }
        call.session.start()
        advanceTimeBy(40_001)
        advanceUntilIdle()
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_JOIN))
    }

    @Test
    fun `a join the SDK never answers is cut off at 40 s, left, and ends as a connection failure, not the other side's end`() = runTest {
        val call = call(direct())
        var cancelled = false
        call.rtc.join = {
            try {
                awaitCancellation()
            } finally {
                // Rust's cancelled join tells its end, as a leave would
                cancelled = true
                call.rtc.send(SpiralRtcUpdate.Ended(SpiralRtcLeaveReason.USER_HUNG_UP))
            }
        }
        call.session.start()
        advanceTimeBy(39_000)
        runCurrent()
        // Rust answers every join within 35 s; the ceiling is for one that never does
        assertThat(call.session.state.value.end).isNull()
        assertThat(cancelled).isFalse()

        advanceTimeBy(1_001)
        advanceUntilIdle()

        assertThat(cancelled).isTrue()
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
        assertThat(call.log.count("leave")).isEqualTo(1)
        assertThat(call.log.entries).containsAtLeast("join", "leave", "close").inOrder()
        assertThat(call.log.entries).containsNoneOf("credentials", "connect")
        assertThat(call.log.entries.filter { it.startsWith("tone:") }).isEmpty()
    }

    @Test
    fun `a failed start disconnects before it leaves and plays no tone`() = runTest {
        val call = call(direct())
        call.transport.setMicrophone = { throw TransportException.MicrophoneUnavailable("permission") }
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
        assertThat(call.log.entries).containsAtLeast("disconnect", "leave", "release", "close", "audio-release").inOrder()
        assertThat(call.log.entries).doesNotContain("tone:${CallTone.ENDED}")
    }

    @Test
    fun `a start step that throws instead of failing ends the call, and gives everything back`() = runTest {
        val call = call(direct())
        call.createFailure = IllegalStateException("no WebRTC")
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
        assertThat(call.state).isEqualTo(CallState.ENDED)
        assertThat(call.log.entries).containsAtLeast("claim", "close", "audio-release").inOrder()
    }

    @Test
    fun `a start step that throws a cancellation not ours ends the call too`() = runTest {
        val call = call(direct())
        call.createFailure = CancellationException("LiveKit's room scope went")
        call.session.start()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
        assertThat(call.state).isEqualTo(CallState.ENDED)
        assertThat(call.log.entries).contains("audio-release")
    }

    @Test
    fun `a cancellation thrown while freeing doesn't keep the rest from being freed`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.rtc.closeThrows = CancellationException("the SDK's scope went")

        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.log.entries).containsAtLeast("close", "audio-release").inOrder()
        assertThat(call.state).isEqualTo(CallState.ENDED)
    }

    @Test
    fun `a stop step that throws still frees everything and ends the call`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.failingTone = CallTone.ENDED

        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.state).isEqualTo(CallState.ENDED)
        assertThat(call.log.entries).containsAtLeast("tone:${CallTone.ENDED}", "release", "close", "audio-release").inOrder()
    }

    @Test
    fun `a camera that doesn't start leaves an audio call that says so`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO, hasRoomCall = true))
        call.transport.setCamera = { throw TransportException.CameraUnavailable("busy") }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.session.state.value.didDowngradeToAudio).isTrue()
        assertThat(call.session.state.value.isOver).isFalse()
        assertThat(call.log.entries).doesNotContain("speaker-for-camera")
    }

    // The start isn't cancelled at its bound (bounded): without an "off" the camera would come on in an audio call
    @Test
    fun `a camera given up as too slow is turned off, so it never lands later`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO, hasRoomCall = true))
        call.transport.setCamera = { isOn -> if (isOn) delay(15_000) }
        call.session.start()
        advanceTimeBy(12_000)

        assertThat(call.session.state.value.didDowngradeToAudio).isTrue()
        assertThat(call.log.entries.filter { it.startsWith("camera:") }).containsExactly("camera:true", "camera:false").inOrder()
    }

    // endregion

    // region Whether the start rings (Rust's rule, SDK spiral.8)

    @Test
    fun `a lone assistant of our server left in the call is asked of Rust, and its ring rings the room`() = runTest {
        assertStart(among = listOf(membership("@assistant-red:spiral.test", "AGENT")), rustRings = true, sends = RtcNotificationType.RING)
    }

    @Test
    fun `another server's assistant is asked of Rust, and its join joins without a ring`() = runTest {
        assertStart(among = listOf(membership("@assistant-red:other.org", "AGENT")), rustRings = false, sends = null)
    }

    @Test
    fun `my own memberships, this device's not yet gone and a second device's, go to Rust, and its ring rings the room`() = runTest {
        assertStart(among = listOf(OWN_MEMBERSHIP, membership(OWN_USER, "TABLET")), rustRings = true, sends = RtcNotificationType.RING)
    }

    @Test
    fun `someone else in the room's call is joined without a ring`() = runTest {
        assertStart(among = listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP), rustRings = false, sends = null)
    }

    /** A start in a room whose call has the memberships [among], where Rust answers [rustRings]: the join [sends] that, the question checked. */
    private fun TestScope.assertStart(among: List<SpiralRtcMembership>, rustRings: Boolean, sends: RtcNotificationType?) {
        val call = call(direct(hasRoomCall = true))
        call.rtc.memberships = { Result.success(among) }
        call.startRings = { _, _ -> rustRings }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.rtc.joins.single().notificationType).isEqualTo(sends)
        // The users' raw ids, a user once per device, nobody left out: who counts is Rust's
        assertThat(call.ringAsks).containsExactly(false to among.map { it.userId })
    }

    @Test
    fun `a call's members that can't be read are told to Rust as unread, not as nobody`() = runTest {
        val call = call(direct(hasRoomCall = true))
        call.rtc.memberships = { Result.failure(IllegalStateException("offline")) }
        call.startRings = { _, participants -> participants == null }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.ringAsks).containsExactly(false to null)
        assertThat(call.rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
    }

    @Test
    fun `a read of the call's members that never ends is unread at its bound, and the call starts then`() = runTest {
        val call = call(direct(hasRoomCall = true))
        call.rtc.memberships = { awaitCancellation() }
        call.startRings = { _, participants -> participants == null }
        call.session.start()
        advanceTimeBy(CallBounds().read.inWholeMilliseconds - 1)
        assertThat(call.rtc.joins).isEmpty()
        advanceTimeBy(1_000)

        assertThat(call.ringAsks).containsExactly(false to null)
        assertThat(call.rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
    }

    @Test
    fun `a room that shows no call has nobody in it, asked of Rust without a read`() = runTest {
        val call = call(direct())
        call.rtc.memberships = { error("not read") }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.ringAsks).containsExactly(false to emptyList<UserId>())
        assertThat(call.rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
        assertThat(call.state).isEqualTo(CallState.RINGING)
    }

    @Test
    fun `an answer doesn't ring and waits for no read`() = runTest {
        val call = call(direct(hasRoomCall = true).copy(isAnswer = true))
        call.rtc.memberships = { error("not read") }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.ringAsks).containsExactly(true to null)
        assertThat(call.rtc.joins.single().notificationType).isNull()
    }

    // endregion

    // region Rings and ends

    @Test
    fun `the peer's decline ends a ringing 1-1 with the busy tone`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)

        call.declines.emit(UserId(PEER_USER))
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Declined)
        assertThat(call.log.entries).contains("tone:${CallTone.BUSY}")
    }

    @Test
    fun `my own other device declining doesn't end my call`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)

        call.declines.emit(UserId(OWN_USER))
        advanceTimeBy(1_000)

        assertThat(call.state).isEqualTo(CallState.RINGING)
    }

    @Test
    fun `an unanswered ring ends after its 30 s`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(29_000)
        assertThat(call.state).isEqualTo(CallState.RINGING)

        advanceUntilIdle()
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Unanswered)
    }

    @Test
    fun `hang-up silences the media, plays the end tone, leaves, then disconnects and frees`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.log.entries).containsAtLeast(
            "microphone:false",
            "tone:${CallTone.ENDED}",
            "leave",
            "disconnect",
            "release",
            "close",
            "audio-release",
        ).inOrder()
        assertThat(call.state).isEqualTo(CallState.ENDED)
    }

    @Test
    fun `the end tone plays its whole length before the leave`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        call.session.hangUp()
        advanceTimeBy(600)
        assertThat(call.log.entries).doesNotContain("leave")
        advanceTimeBy(100)
        assertThat(call.log.entries).contains("leave")
    }

    @Test
    fun `a mute asked of an ended call is done, and an unmute is refused`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.session.setMicrophone(false)).isTrue()
        assertThat(call.session.setMicrophone(true)).isFalse()
    }

    @Test
    fun `the call's own leave echoing as the core's end doesn't end it twice`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        call.session.hangUp()
        call.rtc.send(SpiralRtcUpdate.Ended(io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcLeaveReason.USER_HUNG_UP))
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.UserHungUp)
        assertThat(call.log.count("leave")).isEqualTo(1)
    }

    // endregion

    // region Reconnects and rejoins

    @Test
    fun `a hard drop rejoins once with fresh credentials and the microphone as it was`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        assertThat(call.session.setMicrophone(false)).isTrue()
        call.rtc.credentials = {
            delay(500)
            Result.success(FakeSpiralRtcSession.CREDENTIALS)
        }

        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        runCurrent()
        assertThat(call.state).isEqualTo(CallState.RECONNECTING)
        advanceTimeBy(1_000)

        // The rejoin's connect forgot the wishes: a muted microphone is published muted again (W8 § 1.5)
        val rejoin = call.log.entries.lastIndexOf("connect")
        assertThat(rejoin).isGreaterThan(call.log.indexOf("connect"))
        assertThat(call.log.entries.subList(rejoin, call.log.entries.size)).contains("microphone:false")
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
    }

    @Test
    fun `hang-up during the rejoin disconnects the late transport`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.transport.connect = { delay(5_000) }

        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        advanceTimeBy(1_000)
        call.session.hangUp()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.UserHungUp)
        val late = call.log.entries.lastIndexOf("connected")
        assertThat(call.log.entries.subList(late, call.log.entries.size)).containsAtLeast("disconnect", "release").inOrder()
        assertThat(call.log.entries.subList(late, call.log.entries.size)).doesNotContain("microphone:true")
    }

    @Test
    fun `a second hard drop fails the call as disconnected`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        advanceTimeBy(1_000)
        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.DISCONNECTED))
    }

    @Test
    fun `a full reconnect has 30 s, and its end walks the subscriptions again`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        val walks = call.transport.plans.size

        call.transport.send(TransportEvent.Connection(LinkState.RECONNECTING))
        runCurrent()
        assertThat(call.state).isEqualTo(CallState.RECONNECTING)
        assertThat(call.log.entries.last()).isEqualTo("tone:${CallTone.RECONNECTING}")

        call.transport.send(TransportEvent.Connection(LinkState.CONNECTED))
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.transport.plans.size).isGreaterThan(walks)
    }

    @Test
    fun `a reconnect that lasts 30 s loses the connection`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        call.transport.send(TransportEvent.Connection(LinkState.RECONNECTING))
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.ConnectionLost)
    }

    // endregion

    // region Holds

    @Test
    fun `a phone call holds the call, mutes it and tells the peers, and its end resumes it`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.log.entries.takeLast(2)).containsExactly("microphone:false", "announce:true").inOrder()

        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.log.entries.takeLast(2)).containsExactly("microphone:true", "announce:false").inOrder()
    }

    @Test
    fun `a hold during the ring is placed again when the peer answers while the phone call goes on`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        // Dropped while ringing, as on iOS
        assertThat(call.state).isEqualTo(CallState.RINGING)

        call.peerJoins()

        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.log.entries).contains("announce:true")
    }

    @Test
    fun `an answer during a phone call goes straight into the hold, published muted`() = runTest {
        val call = call(direct(hasRoomCall = true).copy(isAnswer = true))
        call.audio.isPhoneCallActive.value = true
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.log.entries).contains("microphone:false")
        assertThat(call.log.entries).doesNotContain("microphone:true")
        assertThat(call.log.entries).contains("announce:true")
    }

    // endregion

    // region Keys

    @Test
    fun `our own key is installed before the senders move to it`() = runTest {
        val call = call(direct())
        call.session.start()
        runCurrent()

        call.rtc.send(SpiralRtcUpdate.OwnEncryptionKeyChanged(SpiralRtcKey(OWN_IDENTITY, 3, ByteArray(16))))
        runCurrent()

        assertThat(call.log.entries.takeLast(2)).containsExactly("key:$OWN_IDENTITY:3", "senders:3").inOrder()
    }

    @Test
    fun `an own key that can't be installed ends the call rather than send frames nobody can read`() = runTest {
        val call = call(direct())
        call.transport.installs = { false }
        call.session.start()
        runCurrent()

        call.rtc.send(SpiralRtcUpdate.OwnEncryptionKeyChanged(SpiralRtcKey(OWN_IDENTITY, 0, ByteArray(16))))
        advanceUntilIdle()

        assertThat(call.log.entries).doesNotContain("senders:0")
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT))
    }

    @Test
    fun `a peer's key is installed even before the peer is known, and authorises their media`() = runTest {
        val call = call(direct(encrypted = true))
        call.session.start()
        advanceTimeBy(1_000)

        call.rtc.send(SpiralRtcUpdate.EncryptionKeyReceived(SpiralRtcKey(PEER_IDENTITY, 0, ByteArray(16))))
        runCurrent()
        assertThat(call.log.entries).contains("key:$PEER_IDENTITY:0")

        call.peerJoins()
        assertThat(call.session.state.value.derived?.authorizedIdentities).containsExactly(PEER_IDENTITY)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
    }

    // endregion

    // region Language and intent

    @Test
    fun `my language rides the join, and a change republishes it once`() = runTest {
        val call = call(group(), language = "uk")
        call.session.start()
        advanceTimeBy(1_000)
        assertThat(call.rtc.joins.single().language).isEqualTo("uk")
        assertThat(call.rtc.languages).isEmpty()

        call.session.setLanguage(aCallLanguage("pt-BR"))
        call.session.setLanguage(aCallLanguage("pt-BR"))
        advanceTimeBy(1_000)

        assertThat(call.rtc.languages).containsExactly("pt-BR")
    }

    @Test
    fun `a language changed during the join is republished after it, once`() = runTest {
        val call = call(group(), language = "uk")
        call.rtc.join = {
            call.session.setLanguage(aCallLanguage("pt-BR"))
            delay(1_000)
            Result.success(Unit)
        }
        call.session.start()
        advanceTimeBy(3_000)

        assertThat(call.rtc.joins.single().language).isEqualTo("uk")
        assertThat(call.rtc.languages).containsExactly("pt-BR")
    }

    @Test
    fun `a language that comes while the call runs (the catalog read, the app's language changed) is republished once`() = runTest {
        val call = call(group(), language = "uk")
        call.session.start()
        advanceTimeBy(1_000)

        call.languages.emit(aCallLanguage("uk"))
        call.languages.emit(aCallLanguage("en"))
        advanceTimeBy(1_000)

        assertThat(call.rtc.joins.single().language).isEqualTo("uk")
        assertThat(call.rtc.languages).containsExactly("en")
    }

    @Test
    fun `no language any more while the call runs takes the published one back`() = runTest {
        val call = call(group(), language = "uk")
        call.session.start()
        advanceTimeBy(1_000)

        call.languages.emit(aCallLanguage(null))
        advanceTimeBy(1_000)

        assertThat(call.rtc.languages).containsExactly(null)
    }

    @Test
    fun `a language that comes during the join is republished after it, once`() = runTest {
        val call = call(group())
        call.rtc.join = {
            call.languages.emit(aCallLanguage("uk"))
            delay(1_000)
            Result.success(Unit)
        }
        call.session.start()
        advanceTimeBy(3_000)

        assertThat(call.rtc.joins.single().language).isNull()
        assertThat(call.rtc.languages).containsExactly("uk")
    }

    @Test
    fun `a failed republish is sent again`() = runTest {
        val call = call(group())
        var fails = true
        call.rtc.updateLanguage = { if (fails) Result.failure(IllegalStateException("no")) else Result.success(Unit) }
        call.session.start()
        advanceTimeBy(1_000)

        call.session.setLanguage(aCallLanguage("uk"))
        advanceTimeBy(1_000)
        fails = false
        advanceTimeBy(CallBounds().languageRetry.inWholeMilliseconds)

        assertThat(call.rtc.languages).containsExactly("uk", "uk")
    }

    // region Seen

    @Test
    fun `a call nobody can see pauses its camera, and seen again the camera comes back`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        assertThat(call.transport.isCameraEnabled).isTrue()

        call.session.setSeen(false)
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isFalse()

        call.session.setSeen(true)
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isTrue()
    }

    @Test
    fun `a camera the person turned off stays off when the call is seen again`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.session.setCamera(false)

        call.session.setSeen(false)
        advanceTimeBy(1_000)
        call.session.setSeen(true)
        advanceTimeBy(1_000)

        assertThat(call.transport.isCameraEnabled).isFalse()
        assertThat(call.log.entries.count { it == "camera:true" }).isEqualTo(1)
    }

    @Test
    fun `a video call that connects while nobody can see it starts without its camera until it is seen`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.setSeen(false)
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        assertThat(call.log.entries).doesNotContain("camera:true")

        call.session.setSeen(true)
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isTrue()
    }

    @Test
    fun `a camera turned on during a hold goes out with the resume, and one turned off again doesn't`() = runTest {
        for (staysOn in listOf(true, false)) {
            val call = call(direct(media = CallMedia.AUDIO))
            call.session.start()
            advanceTimeBy(1_000)
            call.peerJoins()
            call.audio.isPhoneCallActive.value = true
            advanceTimeBy(1_000)
            assertThat(call.state).isEqualTo(CallState.ON_HOLD)

            assertThat(call.session.setCamera(true)).isTrue()
            if (!staysOn) assertThat(call.session.setCamera(false)).isTrue()
            advanceTimeBy(1_000)
            assertThat(call.log.entries).doesNotContain("camera:true")

            call.audio.isPhoneCallActive.value = false
            advanceTimeBy(1_000)
            assertThat(call.state).isEqualTo(CallState.CONNECTED)
            assertThat(call.transport.isCameraEnabled).isEqualTo(staysOn)
            assertThat("camera:true" in call.log.entries).isEqualTo(staysOn)
        }
    }

    @Test
    fun `held, the camera's button shows what the person wished, and never goes off and on again as the call resumes`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        val shown = mutableListOf<Boolean>()
        backgroundScope.launch { call.session.state.collect { shown += it.isCameraOn } }
        runCurrent()
        assertThat(shown).containsExactly(true)
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.session.state.value.isCameraEnabled).isFalse()

        // The engine takes a moment to give the camera back
        call.transport.setCamera = { delay(500) }
        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(2_000)
        assertThat(call.session.state.value.isCameraEnabled).isTrue()
        assertThat(shown.toSet()).containsExactly(true)
    }

    @Test
    fun `held, a tap on the camera's button is seen on it at once`() = runTest {
        val call = call(direct(media = CallMedia.AUDIO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        fun isShownOn() = call.session.state.value.isCameraOn
        assertThat(isShownOn()).isFalse()
        call.session.setCamera(true)
        assertThat(isShownOn()).isTrue()
        call.session.setCamera(false)
        assertThat(isShownOn()).isFalse()
        assertThat(call.log.entries).doesNotContain("camera:true")
    }

    @Test
    fun `a hold that ends while the connection is made anew leaves the button with what is sent`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        call.transport.connect = { delay(5_000) }
        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        advanceTimeBy(1_000)
        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.RECONNECTING)
        assertThat(call.session.state.value.isCameraOn).isFalse()
        advanceTimeBy(5_000)
        // The media server's own word that the camera is there
        call.changed()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.session.state.value.isCameraOn).isTrue()
        assertThat(call.transport.isCameraEnabled).isTrue()
    }

    /** What is sent, never the wish, once nothing holds the camera back: a button that says on over a dark camera would be a lie. */
    @Test
    fun `a camera that doesn't come back with the resume, or that a tap can't turn on, is shown off`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        call.transport.setCamera = { error("busy") }
        call.audio.isPhoneCallActive.value = false
        // Tried again a moment later, as after a call nobody saw
        advanceTimeBy(3_000)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.session.state.value.isCameraOn).isFalse()
        assertThat(call.session.setCamera(true)).isFalse()
        assertThat(call.session.state.value.isCameraOn).isFalse()
    }

    /** The hold mutes the microphone first, and that can take a while. */
    @Test
    fun `a camera turned off while the hold is still muting stays off at the resume`() = runTest {
        val call = connected(CallMedia.VIDEO)
        call.transport.setMicrophone = { delay(500) }
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(100)
        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.transport.isCameraEnabled).isFalse()
        assertThat(call.session.state.value.isCameraOn).isTrue()

        call.session.setCamera(false)
        advanceTimeBy(2_000)
        assertThat(call.transport.isCameraEnabled).isFalse()
        assertThat(call.session.state.value.isCameraOn).isFalse()

        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(2_000)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.transport.isCameraEnabled).isFalse()
        // The person's own word, held or not
        assertThat(call.rtc.intents).containsExactly(CallIntent.AUDIO)
    }

    /** LiveKit sets our camera aside while it connects anew and publishes it again after: it is told of the hold though it says off. */
    @Test
    fun `a held call goes dark at once, however long its mute takes`() = runTest {
        val call = connected(CallMedia.VIDEO)
        call.transport.setMicrophone = { enabled -> if (!enabled) delay(5_000) }
        val asked = call.log.entries.size

        call.session.holdSilenced(HoldCause.OTHER_CALL)
        runCurrent()
        assertThat(call.transport.isCameraEnabled).isFalse()
        assertThat(call.session.state.value.isCameraOn).isTrue()

        // The hold's own turn comes after its mute and finds nothing left to ask
        advanceTimeBy(10_000)
        assertThat(call.log.entries.drop(asked).filter { it.startsWith("camera:") }).containsExactly("camera:false")
        assertThat(call.log.entries).contains("announce:true")
    }

    /** Between two connections there is nothing to publish to: the resume mustn't spend the wish on it. */
    @Test
    fun `a held call that drops and is resumed before it is back has its camera and its sound again`() = runTest {
        val call = connected(CallMedia.VIDEO)
        call.session.holdSilenced(HoldCause.OTHER_CALL)
        advanceTimeBy(1_000)
        call.transport.connect = { delay(3_000) }
        call.transport.send(TransportEvent.Lost("dropped"))
        runCurrent()
        call.session.unhold(HoldCause.OTHER_CALL)
        advanceTimeBy(30_000)

        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.transport.isCameraEnabled).isTrue()
        assertThat(call.transport.isMicrophoneEnabled).isTrue()
        assertThat(call.session.state.value.isCameraOn).isTrue()
    }

    @Test
    fun `a call held again while it still resumes is never heard`() = runTest {
        val call = connected(CallMedia.VIDEO)
        call.session.holdSilenced(HoldCause.OTHER_CALL)
        advanceTimeBy(1_000)
        // The hold's word to the others is slow, so the resume waits behind it, and the next hold comes first
        call.transport.setMicrophone = { delay(3_000) }
        call.session.unhold(HoldCause.OTHER_CALL)
        call.session.hold(HoldCause.OTHER_CALL)
        val asked = call.log.entries.size
        advanceTimeBy(20_000)

        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.log.entries.drop(asked)).doesNotContain("microphone:true")
        assertThat(call.log.entries.drop(asked)).doesNotContain("camera:true")
    }

    @Test
    fun `a hold turns off a camera that is on its way, or set aside by a reconnect, not only one that is on`() = runTest {
        val setAside = connected(CallMedia.VIDEO)
        setAside.transport.isCameraSetAside = true
        setAside.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        assertThat(setAside.log.entries.last { it.startsWith("camera:") }).isEqualTo("camera:false")

        val starting = connected(CallMedia.AUDIO)
        starting.transport.setCamera = { enabled -> if (enabled) delay(2_000) }
        backgroundScope.launch { starting.session.setCamera(true) }
        advanceTimeBy(100)
        starting.audio.isPhoneCallActive.value = true
        advanceTimeBy(5_000)
        assertThat(starting.state).isEqualTo(CallState.ON_HOLD)
        assertThat(starting.transport.isCameraEnabled).isFalse()
        assertThat(starting.session.state.value.isCameraOn).isTrue()
        assertThat(starting.log.entries).doesNotContain("speaker-for-camera")

        starting.audio.isPhoneCallActive.value = false
        advanceTimeBy(5_000)
        assertThat(starting.transport.isCameraEnabled).isTrue()
        assertThat(starting.log.entries).contains("speaker-for-camera")
    }

    @Test
    fun `a camera turned on during a hold comes at the resume with what a tap does, the speaker, the intent, no word of a stopped one`() = runTest {
        val call = connected(CallMedia.VIDEO)
        call.session.stopCameraRefusedInBackground()
        advanceTimeBy(1_000)
        assertThat(call.session.state.value.didStopCameraInBackground).isTrue()
        assertThat(call.rtc.intents).containsExactly(CallIntent.AUDIO)
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        val held = call.log.entries.size
        call.session.setCamera(true)
        advanceTimeBy(1_000)
        assertThat(call.log.entries.drop(held)).isEmpty()
        assertThat(call.rtc.intents).containsExactly(CallIntent.AUDIO)

        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isTrue()
        assertThat(call.log.entries.drop(held)).contains("speaker-for-camera")
        assertThat(call.rtc.intents).containsExactly(CallIntent.AUDIO, CallIntent.VIDEO).inOrder()
        assertThat(call.session.state.value.didStopCameraInBackground).isFalse()
    }

    /** They may have picked the earpiece since. */
    @Test
    fun `a camera that was on before the hold, or before nobody saw the call, comes back without moving the sound`() = runTest {
        val call = connected(CallMedia.VIDEO)
        assertThat(call.log.count("speaker-for-camera")).isEqualTo(1)
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(1_000)
        call.session.setSeen(false)
        advanceTimeBy(1_000)
        call.session.setSeen(true)
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isTrue()
        assertThat(call.log.count("speaker-for-camera")).isEqualTo(1)
        // Nor was it ever an audio call
        assertThat(call.rtc.intents).isEmpty()
    }

    @Test
    fun `a camera that failed starts at no later resume without a tap, whether a tap failed or a resume, or the call's return`() = runTest {
        val failures = mapOf<String, suspend (Call) -> Unit>(
            "a tap" to { assertThat(it.session.setCamera(true)).isFalse() },
            "a resume" to {
                it.audio.isPhoneCallActive.value = true
                advanceTimeBy(1_000)
                it.session.setCamera(true)
                it.audio.isPhoneCallActive.value = false
                advanceTimeBy(5_000)
            },
            "seen again" to {
                it.session.setSeen(false)
                advanceTimeBy(1_000)
                it.session.setCamera(true)
                it.session.setSeen(true)
                advanceTimeBy(5_000)
            },
        )
        for ((what, fail) in failures) {
            val call = connected(CallMedia.AUDIO)
            call.transport.setCamera = { enabled -> if (enabled) error("busy") }
            fail(call)
            assertWithMessage(what).that("camera:true" in call.log.entries).isTrue()
            assertWithMessage(what).that(call.session.state.value.isCameraOn).isFalse()
            call.transport.setCamera = {}
            val failed = call.log.entries.size

            call.audio.isPhoneCallActive.value = true
            advanceTimeBy(1_000)
            assertWithMessage(what).that(call.session.state.value.isCameraOn).isFalse()
            call.audio.isPhoneCallActive.value = false
            advanceTimeBy(5_000)
            assertWithMessage(what).that(call.log.entries.drop(failed)).doesNotContain("camera:true")
            // A tap is
            assertWithMessage(what).that(call.session.setCamera(true)).isTrue()
            assertWithMessage(what).that(call.transport.isCameraEnabled).isTrue()
        }
    }

    @Test
    fun `a connection that goes while the camera turns on, or a resume while it is made anew, costs neither the camera nor the video call`() = runTest {
        val call = connected(CallMedia.AUDIO)
        call.transport.setCamera = {
            call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
            delay(100)
            call.transport.setCamera = {}
            error("no room")
        }
        call.session.setCamera(true)
        advanceTimeBy(5_000)
        call.changed()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.session.state.value.isCameraOn).isTrue()
        assertThat(call.rtc.intents).containsExactly(CallIntent.VIDEO)

        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        // Kept for after LiveKit's own reconnect: it says off until then
        call.transport.isCameraSetAside = true
        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(1_000)
        assertThat(call.log.entries.last { it.startsWith("camera:") }).isEqualTo("camera:true")
        assertThat(call.rtc.intents).containsExactly(CallIntent.VIDEO)
    }

    @Test
    fun `a hold that ends while nobody can see the call leaves the camera paused`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        call.session.setSeen(false)
        advanceTimeBy(1_000)

        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.transport.isCameraEnabled).isFalse()

        call.session.setSeen(true)
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isTrue()
    }

    @Test
    fun `a camera turned on while nobody can see the call waits until it is seen`() = runTest {
        val call = call(direct(media = CallMedia.AUDIO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.session.setSeen(false)
        advanceTimeBy(1_000)

        call.session.setCamera(true)
        assertThat(call.transport.isCameraEnabled).isFalse()

        call.session.setSeen(true)
        advanceTimeBy(1_000)
        assertThat(call.transport.isCameraEnabled).isTrue()
    }

    @Test
    fun `a pause is not an audio call, the intent stays video while paused, after an unseen start too`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.setSeen(false)
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.session.setSeen(true)
        advanceTimeBy(1_000)
        call.session.setSeen(false)
        advanceTimeBy(1_000)

        assertThat(call.rtc.intents).doesNotContain(CallIntent.AUDIO)
    }

    @Test
    fun `a rejoin while nobody can see the call leaves the camera paused`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.session.setSeen(false)
        advanceTimeBy(1_000)
        val paused = call.log.entries.size

        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        advanceTimeBy(2_000)

        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.log.entries.subList(paused, call.log.entries.size)).doesNotContain("camera:true")
    }

    @Test
    fun `a return of the camera that failed isn't tried again once the person turned the camera off`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.session.setSeen(false)
        advanceTimeBy(1_000)
        call.transport.setCamera = { enabled -> if (enabled) error("busy") }

        call.session.setSeen(true)
        runCurrent()
        call.session.setCamera(false)
        advanceTimeBy(5_000)

        assertThat(call.log.entries.count { it == "camera:true" }).isEqualTo(2)
    }

    @Test
    fun `a pause that fails is tried again, so the camera doesn't keep sending unseen`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        var fails = 1
        call.transport.setCamera = { enabled -> if (!enabled && fails-- > 0) error("busy") }

        call.session.setSeen(false)
        advanceTimeBy(1_000)

        assertThat(call.log.entries.count { it == "camera:false" }).isEqualTo(2)
        assertThat(call.transport.isCameraEnabled).isFalse()
    }

    // endregion

    @Test
    fun `a camera turned on republishes the intent and puts the call on the speaker`() = runTest {
        val call = call(direct(hasRoomCall = true))
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.session.setCamera(true)).isTrue()

        assertThat(call.rtc.intents).containsExactly(CallIntent.VIDEO)
        assertThat(call.log.entries).contains("speaker-for-camera")
    }

    // endregion

    // region Whom the call is with, and its end (Rust's rule, SDK spiral.13)

    @Test
    fun `a ring is answered and a call ends when Rust says so, and not by who is there`() = runTest {
        val call = call(direct())
        var party = SpiralCallParty(mayBeHere = true)
        call.translation.answer = { facts, _ -> aCallLook(facts, party = party) }
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        assertThat(call.state).isEqualTo(CallState.RINGING)
        party = SpiralCallParty(mayBeHere = true, isAnswered = true)
        call.changed()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        // Everybody is gone from the media server, and Rust waits for them
        call.transport.participants = emptyList()
        party = SpiralCallParty(isAnswered = true)
        call.changed()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        party = SpiralCallParty(isAnswered = true, isOver = true)
        call.changed()
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
    }

    @Test
    fun `the end is looked for when Rust asked for it, with nothing else changed`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        val goneAt = testScheduler.currentTime + 3_000
        call.translation.answer = { facts, now ->
            aCallLook(facts, nextLookAtMs = goneAt.takeIf { now < it }, party = SpiralCallParty(isAnswered = true, isOver = now >= goneAt))
        }
        call.transport.participants = emptyList()
        call.changed()
        advanceTimeBy(2_900)
        assertThat(call.session.state.value.end).isNull()
        advanceTimeBy(200)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
    }

    /** Rust waits for a muted person at any time in a call: each of its moments looks when Rust said, though nothing else changes. */
    @Test
    fun `in every moment of a call the end is looked for at the time Rust named, and a person who is back takes it away`() = runTest {
        val moments = mapOf<String, (Call) -> Unit>(
            "connected" to {},
            "held" to { it.audio.isPhoneCallActive.value = true },
            "unseen" to { it.session.setSeen(false) },
            "reconnecting" to {
                it.transport.link = SpiralCallLink.Reconnecting
                it.transport.send(TransportEvent.Connection(LinkState.RECONNECTING))
            },
            "rejoined" to { it.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN")) },
        )
        for ((moment, enter) in moments) {
            for (isBack in listOf(false, true)) {
                val call = call(direct())
                call.session.start()
                advanceTimeBy(1_000)
                call.peerJoins()
                enter(call)
                advanceTimeBy(1_000)
                val goneAt = testScheduler.currentTime + 8_000
                var isGone = true
                call.translation.answer = { facts, now ->
                    val isWaited = isGone && now < goneAt
                    aCallLook(
                        facts,
                        nextLookAtMs = goneAt.takeIf { isWaited },
                        party = SpiralCallParty(mayBeHere = !isGone || isWaited, isAnswered = true, isOver = isGone && !isWaited),
                    )
                }
                call.changed()
                advanceTimeBy(7_900)
                assertWithMessage(moment).that(call.session.state.value.end).isNull()
                if (isBack) {
                    isGone = false
                    call.changed()
                }
                advanceTimeBy(200)
                assertWithMessage("$moment, back: $isBack").that(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded.takeUnless { isBack })
                val looks = call.translation.looks.size
                if (!isBack) {
                    advanceTimeBy(60_000)
                    assertWithMessage("$moment, ended").that(call.translation.looks).hasSize(looks)
                } else {
                    call.session.hangUp()
                    advanceTimeBy(5_000)
                }
            }
        }
    }

    @Test
    fun `the time an answered call would be over is looked at while it still connects, and ends it`() = runTest {
        val call = call(direct().copy(isAnswer = true))
        call.transport.connect = { awaitCancellation() }
        val overAt = testScheduler.currentTime + 8_000
        call.isOverFrom(overAt)
        call.session.start()
        runCurrent()
        call.changed()
        assertThat(call.translation.looks.last().facts.link).isEqualTo(SpiralCallLink.Connecting)
        advanceTimeBy(7_900)
        assertThat(call.state).isEqualTo(CallState.CONNECTING)
        assertThat(call.session.state.value.end).isNull()
        advanceTimeBy(200)
        assertThat(call.translation.looks.last().nowMs).isEqualTo(overAt)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
    }

    @Test
    fun `the time an answered call would be over is looked at on hold too, and ends it`() = runTest {
        val call = call(direct())
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        val overAt = testScheduler.currentTime + 8_000
        call.isOverFrom(overAt)
        call.transport.participants = emptyList()
        call.changed()
        advanceTimeBy(7_900)
        assertThat(call.state).isEqualTo(CallState.ON_HOLD)
        assertThat(call.session.state.value.end).isNull()
        advanceTimeBy(200)
        assertThat(call.translation.looks.last().nowMs).isEqualTo(overAt)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
    }

    @Test
    fun `whoever left before the first connect is noticed at once with it, not once the microphone is out`() = runTest {
        val call = call(direct().copy(isAnswer = true))
        call.translation.answer = { facts, _ ->
            aCallLook(facts, party = SpiralCallParty(isAnswered = true, isOver = facts.link != SpiralCallLink.Connecting))
        }
        call.transport.setMicrophone = { awaitCancellation() }
        call.session.start()
        runCurrent()
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
    }

    @Test
    fun `a rejoin into a call that is over never starts the camera`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        val before = call.log.entries.size
        call.translation.answer = { facts, _ -> aCallLook(facts, party = SpiralCallParty(isAnswered = true, isOver = call.log.count("connected") == 2)) }

        call.transport.send(TransportEvent.Lost("SERVER_SHUTDOWN"))
        advanceUntilIdle()

        assertThat(call.log.count("connected")).isEqualTo(2)
        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
        assertThat(call.log.entries.drop(before)).doesNotContain("camera:true")
    }

    @Test
    fun `a call that is over while a hold ends never gets its camera back`() = runTest {
        val call = call(direct(media = CallMedia.VIDEO))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        call.audio.isPhoneCallActive.value = true
        advanceTimeBy(1_000)
        val held = call.log.entries.size
        call.transport.setMicrophone = { delay(500) }

        call.audio.isPhoneCallActive.value = false
        advanceTimeBy(100)
        call.translation.answer = { facts, _ -> aCallLook(facts, party = SpiralCallParty(isAnswered = true, isOver = true)) }
        call.changed()
        advanceUntilIdle()

        assertThat(call.session.state.value.end).isEqualTo(CallEnd.RemoteEnded)
        assertThat(call.log.entries.drop(held)).doesNotContain("camera:true")
    }

    @Test
    fun `Rust is told whether the call was there before me, an answer and a start that joins, not one that rings`() = runTest {
        fun isJoined(config: CallConfig, rings: Boolean): Boolean {
            val call = call(config)
            call.startRings = { _, _ -> rings }
            call.session.start()
            advanceTimeBy(1_000)
            call.peerJoins()
            return call.translation.looks.map { it.facts.isJoined }.toSet().single()
        }
        assertThat(isJoined(direct(), rings = true)).isFalse()
        assertThat(isJoined(direct(hasRoomCall = true), rings = false)).isTrue()
        assertThat(isJoined(direct().copy(isAnswer = true), rings = false)).isTrue()
    }

    @Test
    fun `whoever has no key yet is told of as not let in`() = runTest {
        val call = call(direct(encrypted = true))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        fun isLetIn() = call.translation.looks.last().facts.connections.single().isAuthorized
        assertThat(isLetIn()).isFalse()
        assertThat(call.state).isEqualTo(CallState.RINGING)
        call.rtc.send(SpiralRtcUpdate.EncryptionKeyReceived(SpiralRtcKey(PEER_IDENTITY, 0, ByteArray(16))))
        advanceTimeBy(1_000)
        assertThat(isLetIn()).isTrue()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
    }

    // endregion

    // region Unencrypted media (Rust's rule, SDK spiral.7)

    @Test
    fun `a track Rust calls unencrypted is refused and makes no tile, asked with the call's encryption and the track's`() = runTest {
        val call = call(direct(encrypted = true))
        val clear = TransportTrack(PEER_IDENTITY, "clear", kind = TrackKind.AUDIO, trackId = "TR_clear", isEncrypted = false)
        val sealed = TransportTrack(PEER_IDENTITY, "sealed", kind = TrackKind.AUDIO, trackId = "TR_sealed", isEncrypted = true)
        call.transport.tracks = listOf(clear, sealed)
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        // Rust's answer, not the app's: the fake says «unencrypted» only for the track declared clear
        assertThat(call.mediaAsks).contains(true to false)
        assertThat(call.mediaAsks).contains(true to true)
        val plan = call.transport.plans.last()
        assertThat(plan.isTrackExcluded(PEER_IDENTITY, "clear", TrackKind.AUDIO, "TR_clear")).isTrue()
        assertThat(plan.isTrackExcluded(PEER_IDENTITY, "sealed", TrackKind.AUDIO, "TR_sealed")).isFalse()
    }

    @Test
    fun `when Rust calls nothing unencrypted, nothing is refused for it`() = runTest {
        val call = call(direct(encrypted = true))
        call.mediaUnencrypted = { _, _ -> false }
        call.transport.tracks = listOf(TransportTrack(PEER_IDENTITY, "clear", kind = TrackKind.AUDIO, trackId = "TR_clear", isEncrypted = false))
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()

        assertThat(call.transport.plans.last().isTrackExcluded(PEER_IDENTITY, "clear", TrackKind.AUDIO, "TR_clear")).isFalse()
    }

    // endregion

    // region The voices, for the drawings

    @Test
    fun `a voice is its person's, of two devices the loudest's, and the call's is the loudest of all`() = runTest {
        val call = connected(CallMedia.AUDIO)
        val tablet = membership(PEER_USER, "TABLET")
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP, tablet)))
        call.transport.participants = listOf(TransportParticipant(PEER_IDENTITY), TransportParticipant(tablet.identity))
        call.changed()
        val voices = call.session.voiceLevels
        assertThat(voices.loudest).isEqualTo(0.0)

        call.transport.levels = mapOf(OWN_IDENTITY to 0.02, PEER_IDENTITY to 0.05, tablet.identity to 0.1, "@stranger:spiral.test:X" to 0.9)

        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.1)
        assertThat(voices.levelOf(OWN_USER)).isEqualTo(0.02)
        assertThat(voices.levelOf("@stranger:spiral.test")).isEqualTo(0.0)
        assertThat(voices.levelOf("@nobody:spiral.test")).isEqualTo(0.0)
        assertThat(voices.loudest).isEqualTo(0.1)
    }

    /** The whole screen is drawn from the state: a level in it would draw it anew several times a second. */
    @Test
    fun `a level changes nothing of the call's state`() = runTest {
        val call = connected(CallMedia.AUDIO)
        val before = call.session.state.value

        for (level in 1..20) {
            call.transport.levels = mapOf(PEER_IDENTITY to level / 100.0)
            assertThat(call.session.voiceLevels.levelOf(PEER_USER)).isEqualTo(level / 100.0)
            advanceTimeBy(400)
        }

        assertThat(call.session.state.value).isSameInstanceAs(before)
    }

    @Test
    fun `there are no voices before the call is up, while it is held, and after its end`() = runTest {
        val call = call(direct())
        call.transport.levels = mapOf(OWN_IDENTITY to 0.1, PEER_IDENTITY to 0.1)
        val voices = call.session.voiceLevels
        assertThat(voices.loudest).isEqualTo(0.0)
        call.session.start()
        advanceTimeBy(1_000)
        call.peerJoins()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.1)

        for (cause in HoldCause.entries) {
            call.session.hold(cause)
            runCurrent()
            assertThat(voices.loudest).isEqualTo(0.0)
            call.session.unhold(cause)
            advanceTimeBy(1_000)
            assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.1)
        }

        call.session.hangUp()
        runCurrent()
        // From the first moment, while the end tone still plays
        assertThat(voices.loudest).isEqualTo(0.0)
        advanceUntilIdle()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.0)
    }

    @Test
    fun `my muted microphone has no voice, from the tap on`() = runTest {
        val call = connected(CallMedia.AUDIO)
        call.transport.levels = mapOf(OWN_IDENTITY to 0.1)
        assertThat(call.session.voiceLevels.levelOf(OWN_USER)).isEqualTo(0.1)
        // The mute's publish hangs
        call.transport.setMicrophone = { delay(30_000) }

        backgroundScope.launch { call.session.setMicrophone(false) }
        runCurrent()

        assertThat(call.session.voiceLevels.loudest).isEqualTo(0.0)
    }

    @Test
    fun `whoever holds me, left, or sends sound Rust calls unencrypted has no voice`() = runTest {
        val call = connected(CallMedia.AUDIO)
        call.transport.levels = mapOf(PEER_IDENTITY to 0.1)
        val voices = call.session.voiceLevels

        call.transport.participants = listOf(TransportParticipant(PEER_IDENTITY, isOnHold = true))
        call.changed()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.0)
        call.transport.participants = listOf(TransportParticipant(PEER_IDENTITY))
        call.changed()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.1)

        call.mediaUnencrypted = { _, isTrackEncrypted -> !isTrackEncrypted }
        call.transport.tracks = listOf(TransportTrack(PEER_IDENTITY, "clear", kind = TrackKind.AUDIO, trackId = "TR_clear", isEncrypted = false))
        call.changed()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.0)
        call.transport.tracks = emptyList()
        call.changed()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.1)

        // Gone by membership, their media still on the SFU for a moment
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP)))
        runCurrent()
        assertThat(voices.levelOf(PEER_USER)).isEqualTo(0.0)
    }

    // endregion

    // region Harness

    private fun direct(
        media: CallMedia = CallMedia.AUDIO,
        hasRoomCall: Boolean = false,
        encrypted: Boolean = false,
    ) = CallConfig(scope = CallScope.DIRECT, media = media, isRoomEncrypted = encrypted, hasRoomCall = hasRoomCall, freshCall = FreshCall.RING)

    private fun group() = CallConfig(scope = CallScope.GROUP, media = CallMedia.AUDIO, isRoomEncrypted = false, hasRoomCall = true, freshCall = FreshCall.RING)

    private fun TestScope.call(config: CallConfig, language: String? = null) = Call(this, config, language)

    /** A 1:1 call with its peer there. */
    private fun TestScope.connected(media: CallMedia) = call(direct(media = media)).also {
        it.session.start()
        advanceTimeBy(1_000)
        it.peerJoins()
    }

    private class Call(private val test: TestScope, config: CallConfig, language: String?) {
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val log = CallLog()
        val rtc = FakeSpiralRtcSession(log)
        val transport = FakeCallTransport(log)
        val audio = FakeCallAudio(log)
        val declines = MutableSharedFlow<UserId>()
        val languages = MutableSharedFlow<CallLanguage>()
        var createFailure: Exception? = null

        /** Rust's answers, as the test gives them (by default: a clear track in an encrypted call), and every question asked. */
        var mediaUnencrypted: (Boolean, Boolean) -> Boolean = { isCallEncrypted, isTrackEncrypted -> isCallEncrypted && !isTrackEncrypted }
        val mediaAsks = mutableListOf<Pair<Boolean, Boolean>>()

        /** Rust's answer to whether the start rings, as the test gives it (by default: a start does), and every question asked. */
        var startRings: (Boolean, List<UserId>?) -> Boolean = { isAnswer, _ -> !isAnswer }
        val ringAsks = mutableListOf<Pair<Boolean, List<UserId>?>>()
        val translation = FakeSpiralCallTranslation()
        val session = CallSession(
            id = "call",
            config = config,
            rtc = rtc,
            transportFactory = { _, _, _ -> createFailure?.let { throw it } ?: transport },
            declines = { declines },
            audio = audio,
            dispatcher = dispatcher,
            // Not the test's background scope: advanceUntilIdle leaves that one's work alone
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            elapsedRealtime = { test.testScheduler.currentTime },
            isMediaUnencrypted = { isCallEncrypted, isTrackEncrypted ->
                mediaAsks += isCallEncrypted to isTrackEncrypted
                mediaUnencrypted(isCallEncrypted, isTrackEncrypted)
            },
            startRings = { isAnswer, participants ->
                ringAsks += isAnswer to participants
                startRings(isAnswer, participants)
            },
            translation = translation,
            appLanguage = { "en-GB" },
            language = aCallLanguage(language),
            languages = languages,
        )

        val state get() = session.state.value.state

        /** Rust: everybody is gone, and an answered call is over from [atMs] on, which it asks to be looked at then. */
        fun isOverFrom(atMs: Long) {
            translation.answer = { facts, now ->
                aCallLook(facts, nextLookAtMs = atMs.takeIf { now < it }, party = SpiralCallParty(isAnswered = true, isOver = now >= atMs))
            }
        }

        fun changed() {
            transport.send(TransportEvent.Changed)
            test.runCurrent()
        }

        /** The peer's membership and their media arrive. */
        fun peerJoins() {
            rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
            transport.participants = listOf(TransportParticipant(PEER_IDENTITY))
            transport.send(TransportEvent.Changed)
            test.advanceTimeBy(1.seconds)
        }
    }

    // endregion
}
