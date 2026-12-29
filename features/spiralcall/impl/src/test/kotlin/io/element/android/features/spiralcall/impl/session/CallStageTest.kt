/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * W7 § 4.9 in the session: a group's stage is the session's, moved by a sustained turn on the monotonic clock, given the top
 * video layer, and held while a screen reader reads it (iOS `NativeCallScreenViewModelTests`' group focus).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallStageTest {
    @Test
    fun `the stage turns to a sustained turn by itself, and the top layer turns with it`() = runTest {
        val call = groupOfThree()
        assertThat(call.staged).isEqualTo(ANNA)
        assertThat(call.transport.plans.last().stagedVideoIdentities).containsExactly(ANNA_IDENTITY)

        call.speaking(BOHDAN)
        advanceTimeBy(900)
        assertThat(call.staged).isEqualTo(ANNA)

        // No event comes: the session looks again when the turn is long enough
        advanceTimeBy(200)
        assertThat(call.staged).isEqualTo(BOHDAN)
        assertThat(call.transport.plans.last().stagedVideoIdentities).containsExactly(BOHDAN_IDENTITY)
    }

    @Test
    fun `a word over the speaker doesn't move the stage`() = runTest {
        val call = groupOfThree()
        call.speaking(BOHDAN)
        advanceTimeBy(600)
        call.speaking()
        advanceTimeBy(5_000)

        assertThat(call.staged).isEqualTo(ANNA)
    }

    @Test
    fun `the staged person leaving gives the stage to the next one`() = runTest {
        val call = groupOfThree()
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, BOHDAN_MEMBERSHIP)))
        call.transport.participants = call.transport.participants.filter { it.identity != ANNA_IDENTITY }
        call.transport.send(TransportEvent.Changed)
        advanceTimeBy(100)

        assertThat(call.staged).isEqualTo(BOHDAN)
    }

    @Test
    fun `a screen reader holds the stage on its person while they are there`() = runTest {
        val call = groupOfThree()
        call.session.holdStage(true)
        call.speaking(BOHDAN)
        advanceTimeBy(5_000)
        assertThat(call.staged).isEqualTo(ANNA)

        call.session.holdStage(false)
        advanceTimeBy(100)
        assertThat(call.staged).isEqualTo(BOHDAN)
    }

    @Test
    fun `a held stage still moves when its person leaves`() = runTest {
        val call = groupOfThree()
        call.session.holdStage(true)
        advanceTimeBy(100)
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, BOHDAN_MEMBERSHIP)))
        call.transport.participants = call.transport.participants.filter { it.identity != ANNA_IDENTITY }
        call.transport.send(TransportEvent.Changed)
        advanceTimeBy(100)

        assertThat(call.staged).isEqualTo(BOHDAN)
    }

    @Test
    fun `an agent never takes the stage, however long it speaks`() = runTest {
        val call = groupOfThree()
        call.transport.participants += TransportParticipant(AGENT_IDENTITY, isSpeaking = true, isAgent = true)
        call.transport.send(TransportEvent.Changed)
        advanceTimeBy(10_000)

        assertThat(call.staged).isEqualTo(ANNA)
    }

    @Test
    fun `a flip to the back camera stops mirroring our picture at once, and a flip back mirrors it again`() = runTest {
        val call = groupOfThree()
        assertThat(call.session.state.value.isFrontCamera).isTrue()

        call.session.switchCamera()
        advanceTimeBy(100)
        assertThat(call.session.state.value.isFrontCamera).isFalse()

        call.session.switchCamera()
        advanceTimeBy(100)
        assertThat(call.session.state.value.isFrontCamera).isTrue()
    }

    @Test
    fun `a 1-1 call has no stage`() = runTest {
        val call = Harness(this, CallScope.DIRECT)
        call.session.start()
        advanceTimeBy(1_000)
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        call.transport.participants = listOf(TransportParticipant(PEER_IDENTITY, isSpeaking = true))
        call.transport.send(TransportEvent.Changed)
        advanceTimeBy(5_000)

        assertThat(call.session.state.value.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.staged).isNull()
        assertThat(call.transport.plans.last().stagedVideoIdentities).isEmpty()
    }

    // region Harness

    /** A connected group call with Anna and Bohdan, both with their cameras on and nobody speaking. */
    private suspend fun TestScope.groupOfThree(): Harness {
        val call = Harness(this, CallScope.GROUP)
        call.session.start()
        advanceTimeBy(1_000)
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, ANNA_MEMBERSHIP, BOHDAN_MEMBERSHIP)))
        call.transport.tracks = listOf(camera(ANNA_IDENTITY), camera(BOHDAN_IDENTITY))
        call.speaking()
        advanceTimeBy(100)
        return call
    }

    private fun camera(identity: String) =
        TransportTrack(
            identity,
            name = "camera",
            isSubscribed = true,
            kind = TrackKind.VIDEO,
            trackId = "TR_$identity",
            source = TrackSource.CAMERA,
            isEncrypted = true
        )

    private class Harness(private val test: TestScope, scope: CallScope) {
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val log = CallLog()
        val rtc = FakeSpiralRtcSession(log)
        val transport = FakeCallTransport(log)
        val session = CallSession(
            id = "call",
            config = CallConfig(scope = scope, media = CallMedia.VIDEO, isRoomEncrypted = false, hasRoomCall = true, freshCall = FreshCall.RING),
            rtc = rtc,
            transportFactory = { _, _, _ -> transport },
            declines = { MutableSharedFlow<UserId>() },
            audio = FakeCallAudio(log),
            dispatcher = dispatcher,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            elapsedRealtime = { test.testScheduler.currentTime },
            isMediaUnencrypted = { _, _ -> false },
            startRings = { isAnswer, _ -> !isAnswer },
            translation = FakeSpiralCallTranslation(),
            appLanguage = { "en" },
        )

        val staged get() = session.state.value.stagedUserId

        /** Exactly these people speak from now on. */
        fun speaking(vararg users: String) {
            transport.participants = listOf(ANNA_IDENTITY, BOHDAN_IDENTITY).map { identity ->
                TransportParticipant(identity, isSpeaking = users.any { identity.startsWith("$it:") }, isCameraEnabled = true)
            } + transport.participants.filter { it.isAgent }
            transport.send(TransportEvent.Changed)
        }
    }

    private companion object {
        const val ANNA = "@anna:spiral.test"
        const val BOHDAN = "@bohdan:spiral.test"
        const val ANNA_IDENTITY = "$ANNA:A"
        const val BOHDAN_IDENTITY = "$BOHDAN:B"
        const val AGENT_IDENTITY = "@agent-mira:spiral.test:AGENT"
        val ANNA_MEMBERSHIP = membership(ANNA, "A")
        val BOHDAN_MEMBERSHIP = membership(BOHDAN, "B")
    }

    // endregion
}
