/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.impl.transport.LinkState
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportException
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcLeaveReason
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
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
        val call = call(direct(notification = null))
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
        val call = call(group().copy(notification = FreshCall.RING))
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
        val answering = call(direct(notification = null).copy(isAnswer = true))
        // Someone else is in the room's call: joining it, not starting one
        val joining = call(group()).also { it.rtc.memberships = { Result.success(listOf(OWN_MEMBERSHIP, membership("@bob:spiral.test", "PHONE"))) } }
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
        val call = call(direct(notification = null).copy(isAnswer = true))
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
        val call = call(direct(media = CallMedia.VIDEO, notification = null))
        call.transport.setCamera = { throw TransportException.CameraUnavailable("busy") }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.session.state.value.didDowngradeToAudio).isTrue()
        assertThat(call.session.state.value.isOver).isFalse()
        assertThat(call.log.entries).doesNotContain("speaker-for-camera")
    }

    // endregion

    // region Whether the join rings

    @Test
    fun `a call-back before the leave echoes rings the room`() = runTest {
        val call = call(direct(notification = null))
        call.rtc.memberships = { Result.success(listOf(OWN_MEMBERSHIP)) }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
        assertThat(call.state).isEqualTo(CallState.RINGING)
    }

    @Test
    fun `a second device of mine in the call is joined without a ring`() = runTest {
        val call = call(direct(notification = null))
        call.rtc.memberships = { Result.success(listOf(OWN_MEMBERSHIP, membership(OWN_USER, "TABLET"))) }
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.rtc.joins.single().notificationType).isNull()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
    }

    @Test
    fun `an answer on its own membership still doesn't ring`() = runTest {
        val call = call(direct(notification = null).copy(isAnswer = true))
        call.rtc.memberships = { Result.success(listOf(OWN_MEMBERSHIP)) }
        call.session.start()
        advanceTimeBy(1_000)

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
        val call = call(direct(notification = null).copy(isAnswer = true))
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

        call.session.setLanguage("pt-BR")
        call.session.setLanguage("pt-BR")
        advanceTimeBy(1_000)

        assertThat(call.rtc.languages).containsExactly("pt-BR")
    }

    @Test
    fun `a language changed during the join is republished after it, once`() = runTest {
        val call = call(group(), language = "uk")
        call.rtc.join = {
            call.session.setLanguage("pt-BR")
            delay(1_000)
            Result.success(Unit)
        }
        call.session.start()
        advanceTimeBy(3_000)

        assertThat(call.rtc.joins.single().language).isEqualTo("uk")
        assertThat(call.rtc.languages).containsExactly("pt-BR")
    }

    @Test
    fun `a failed republish is sent again`() = runTest {
        val call = call(group())
        var fails = true
        call.rtc.updateLanguage = { if (fails) Result.failure(IllegalStateException("no")) else Result.success(Unit) }
        call.session.start()
        advanceTimeBy(1_000)

        call.session.setLanguage("uk")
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
        val call = call(direct(notification = null))
        call.session.start()
        advanceTimeBy(1_000)

        assertThat(call.session.setCamera(true)).isTrue()

        assertThat(call.rtc.intents).containsExactly(CallIntent.VIDEO)
        assertThat(call.log.entries).contains("speaker-for-camera")
    }

    // endregion

    // region Harness

    private fun direct(
        media: CallMedia = CallMedia.AUDIO,
        notification: FreshCall? = FreshCall.RING,
        encrypted: Boolean = false,
    ) = CallConfig(scope = CallScope.DIRECT, media = media, isRoomEncrypted = encrypted, notification = notification, freshCall = FreshCall.RING)

    private fun group() = CallConfig(scope = CallScope.GROUP, media = CallMedia.AUDIO, isRoomEncrypted = false, notification = null, freshCall = FreshCall.RING)

    private fun TestScope.call(config: CallConfig, language: String? = null) = Call(this, config, language)

    private class Call(private val test: TestScope, config: CallConfig, language: String?) {
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val log = CallLog()
        val rtc = FakeSpiralRtcSession(log)
        val transport = FakeCallTransport(log)
        val audio = FakeCallAudio(log)
        val declines = MutableSharedFlow<UserId>()
        var createFailure: Exception? = null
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
            language = language,
        )

        val state get() = session.state.value.state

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
