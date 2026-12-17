/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMembership
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.DerivationInputs
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.core.derive
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The call screen's rules (W7 § 2, § 9): the status, the end said long enough, the alerts, the sound button, the camera's permission. */
class CallScreenPresenterTest {
    @Test
    fun `while the call starts the screen says Connecting, with nothing to show yet`() = runTest {
        presenter().test {
            val state = awaitItem()
            assertThat(state.status).isEqualTo(CallStatus.Connecting(isEncrypted = false))
            assertThat(state.title).isEmpty()
        }
    }

    @Test
    fun `an encrypted room's call says it sets up encryption, then rings out`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTING), encrypted = true)
        presenter(registry).test {
            assertThat(awaitItem().status).isEqualTo(CallStatus.Connecting(isEncrypted = true))
            registry.put(session(CallState.RINGING), encrypted = true)
            assertThat(awaitItem().status).isEqualTo(CallStatus.Ringing)
        }
    }

    @Test
    fun `a call with one's assistant never waits for others`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED), scope = CallScope.ASSISTANT)
        presenter(registry).test {
            assertThat(awaitItem().status).isEqualTo(CallStatus.Present(people = 0, agents = 0))
        }
    }

    @Test
    fun `alone in a 1-1, it waits for others`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        presenter(registry).test {
            assertThat(awaitItem().status).isEqualTo(CallStatus.Waiting(agents = 0))
        }
    }

    @Test
    fun `my own hang-up leaves at once`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        presenter(registry).test {
            awaitItem()
            registry.put(session(CallState.CONNECTED, end = CallEnd.UserHungUp))
            assertThat(awaitItem().status).isInstanceOf(CallStatus.Ended::class.java)
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `the peer's end is said for 1·5 s, with the call's length, and the screen keeps it after the registry let the call go`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED, connectedAtMs = 0))
        presenter(registry, clock = { testScheduler.currentTime }).test {
            awaitItem()
            testScheduler.advanceTimeBy(60_000)
            registry.put(session(CallState.CONNECTED, end = CallEnd.RemoteEnded, connectedAtMs = 0))
            val ended = awaitItem()
            assertThat(ended.status).isEqualTo(CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 60_000))
            assertThat(ended.isVideoLive).isFalse()
            registry.calls.value = emptyMap()
            // The registry let the call go: the screen still says how it ended
            assertThat(awaitItem().status).isEqualTo(CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 60_000))
            testScheduler.advanceTimeBy(1_400)
            expectNoEvents()
            testScheduler.advanceTimeBy(200)
            val closing = awaitItem()
            assertThat(closing.shouldClose).isTrue()
            assertThat(closing.status).isEqualTo(CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 60_000))
        }
    }

    @Test
    fun `a failure says why, and goes by itself after 3 s`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTING, end = CallEnd.Failed(CallFailure.SERVER_UNREACHABLE)))
        presenter(registry).test {
            assertThat(awaitItem().alert).isEqualTo(CallAlert.Failed(CallFailure.SERVER_UNREACHABLE))
            testScheduler.advanceTimeBy(3_001)
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `a start that fails and is let go between two frames still says why, and goes after 3 s`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTING))
        presenter(registry).test {
            assertThat(awaitItem().status).isEqualTo(CallStatus.Connecting(isEncrypted = false))
            // Nothing to leave or disconnect: the end and the teardown come together, and the screen never saw the end in calls
            registry.endAndLetGo(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)))
            val failed = expectMostRecentItem()
            assertThat(failed.alert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
            assertThat(failed.shouldClose).isFalse()
            testScheduler.advanceTimeBy(3_001)
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `a screen that never followed its call says no old end of it, and closes`() = runTest {
        // A stale notification's screen: the call ended before this screen saw it
        val registry = FakeCallRegistry()
        registry.put(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)))
        registry.endAndLetGo(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)))
        val presenter = CallScreenPresenter(
            callId = MutableStateFlow(CALL),
            startAlert = MutableStateFlow(null),
            registry = registry,
            audio = FakeCallAudio(CallLog()),
            clock = { 0L },
            hasCameraPermission = { true },
            onEndWhileStarting = {},
        )
        presenter.test {
            val state = awaitItem()
            assertThat(state.alert).isNull()
            assertThat(state.shouldClose).isTrue()
        }
    }

    @Test
    fun `a screen's own call that failed before its first frame says why, and goes after 3 s`() = runTest {
        // The screen's own start or answer: the join failed and the call was let go before the screen drew once
        val registry = FakeCallRegistry()
        registry.put(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)))
        registry.endAndLetGo(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)))
        val presenter = CallScreenPresenter(
            callId = MutableStateFlow(CALL),
            startAlert = MutableStateFlow(null),
            registry = registry,
            audio = FakeCallAudio(CallLog()),
            clock = { 0L },
            hasCameraPermission = { true },
            onEndWhileStarting = {},
            isOwnCall = { it == CALL },
        )
        presenter.test {
            val failed = awaitItem()
            assertThat(failed.alert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
            assertThat(failed.shouldClose).isFalse()
            testScheduler.advanceTimeBy(3_001)
            assertThat(expectMostRecentItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `a second call in the room right after a failed one says Connecting, not the old alert`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTING))
        val callId = MutableStateFlow<String?>(CALL)
        val presenter = CallScreenPresenter(
            callId = callId,
            startAlert = MutableStateFlow(null),
            registry = registry,
            audio = FakeCallAudio(CallLog()),
            clock = { 0L },
            hasCameraPermission = { true },
            onEndWhileStarting = {},
        )
        presenter.test {
            awaitItem()
            registry.endAndLetGo(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)))
            assertThat(expectMostRecentItem().alert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
            // The person calls again from the same room: a new call, the same screen
            registry.calls.value += SECOND_CALL to registry.ended.value.getValue(CALL).copy(id = SECOND_CALL, state = session(CallState.CONNECTING))
            callId.value = SECOND_CALL
            val again = expectMostRecentItem()
            assertThat(again.status).isEqualTo(CallStatus.Connecting(isEncrypted = false))
            assertThat(again.alert).isNull()
            assertThat(again.shouldClose).isFalse()
        }
    }

    @Test
    fun `End on a screen whose call is already over closes it`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTING))
        presenter(registry).test {
            awaitItem()
            // Over and gone, its end never seen: End still leaves
            registry.calls.value = emptyMap()
            expectMostRecentItem().eventSink(CallScreenEvent.HangUp)
            assertThat(awaitItem().shouldClose).isTrue()
            assertThat(registry.hungUp).isEmpty()
        }
    }

    @Test
    fun `a failure's OK closes the screen`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTING, end = CallEnd.Failed(CallFailure.COULD_NOT_JOIN)))
        presenter(registry).test {
            awaitItem().eventSink(CallScreenEvent.DismissAlert)
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `a refused microphone says so, and its dismissal closes the screen`() = runTest {
        val startAlert = MutableStateFlow<CallAlert?>(CallAlert.MicrophoneDenied)
        presenter(startAlert = startAlert).test {
            awaitItem().also { assertThat(it.alert).isEqualTo(CallAlert.MicrophoneDenied) }.eventSink(CallScreenEvent.DismissAlert)
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `a camera that didn't start is said once`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
        presenter(registry).test {
            awaitItem().also { assertThat(it.alert).isEqualTo(CallAlert.CameraFailed) }.eventSink(CallScreenEvent.DismissAlert)
            assertThat(awaitItem().alert).isNull()
        }
    }

    @Test
    fun `a camera stopped in the background is said until it is on again`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED).copy(didStopCameraInBackground = true))
        presenter(registry).test {
            assertThat(awaitItem().didStopCameraInBackground).isTrue()
            registry.put(session(CallState.CONNECTED).copy(didStopCameraInBackground = false, isCameraEnabled = true))
            assertThat(awaitItem().didStopCameraInBackground).isFalse()
        }
    }

    @Test
    fun `the first video asks for the camera, refused, it says so with Settings`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        presenter(registry, hasCamera = false).test {
            awaitItem().eventSink(CallScreenEvent.ToggleCamera)
            awaitItem().also { assertThat(it.isCameraPermissionRequested).isTrue() }.eventSink(CallScreenEvent.CameraPermission(isGranted = false))
            var denied = awaitItem()
            while (denied.alert == null) denied = awaitItem()
            assertThat(denied.isCameraPermissionRequested).isFalse()
            assertThat(denied.alert).isEqualTo(CallAlert.CameraDenied)
        }
    }

    @Test
    fun `without a headset the sound button toggles the speaker, with one it opens the picker`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        val audio = FakeCallAudio(CallLog())
        audio.routes.value = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Earpiece)
        presenter(registry, audio = audio).test {
            awaitItem().eventSink(CallScreenEvent.ToggleSpeaker)
            assertThat(audio.picked).containsExactly(AudioRoute.Speaker)
            val headset = AudioRoute.External(7, "Buds", AudioRoute.External.Kind.BLUETOOTH)
            audio.routes.value = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker, headset), headset)
            awaitItem().eventSink(CallScreenEvent.ToggleSpeaker)
            awaitItem().also { assertThat(it.isRoutePickerShown).isTrue() }.eventSink(CallScreenEvent.SelectRoute(AudioRoute.Earpiece))
            assertThat(awaitItem().isRoutePickerShown).isFalse()
            assertThat(audio.picked).containsExactly(AudioRoute.Speaker, AudioRoute.Earpiece).inOrder()
        }
    }

    @Test
    fun `a screen opened for a call that is gone closes`() = runTest {
        val presenter = CallScreenPresenter(
            callId = MutableStateFlow(CALL),
            startAlert = MutableStateFlow(null),
            registry = FakeCallRegistry(),
            audio = FakeCallAudio(CallLog()),
            clock = { 0L },
            hasCameraPermission = { true },
            onEndWhileStarting = {},
        )
        presenter.test {
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `End hangs up the screen's own call`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        presenter(registry).test {
            awaitItem().eventSink(CallScreenEvent.HangUp)
            assertThat(registry.hungUp).containsExactly(CALL)
        }
    }

    // Check of a fix: End while the call still starts gives the start up, it doesn't only close the screen
    @Test
    fun `End while the call still starts gives the start up and closes`() = runTest {
        var startsLeft = 0
        presenter(onEndWhileStarting = { startsLeft++ }).test {
            awaitItem().eventSink(CallScreenEvent.HangUp)
            assertThat(awaitItem().shouldClose).isTrue()
            assertThat(startsLeft).isEqualTo(1)
        }
    }

    // region Two calls (K3-8, W7 § 8.4)

    @Test
    fun `the active call's screen names the call held behind it, and the pill swaps them`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        registry.add("held", "Marta", session(CallState.ON_HOLD))
        registry.slots.value = Slots(
            active = CallRef(CALL, "@me:spiral.test", "!dm:spiral.test"),
            held = CallRef("held", "@me:spiral.test", "!held:spiral.test"),
        )
        presenter(registry).test {
            val state = expectMostRecentItem()
            assertThat(state.heldCall).isEqualTo(HeldCall("Marta"))
            state.eventSink(CallScreenEvent.Swap)
            assertThat(registry.swaps).isEqualTo(1)
        }
    }

    @Test
    fun `no pill on a call that is itself held, nor once the call is over`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.ON_HOLD))
        registry.add("active", "Marta", session(CallState.CONNECTED))
        registry.slots.value = Slots(
            active = CallRef("active", "@me:spiral.test", "!active:spiral.test"),
            held = CallRef(CALL, "@me:spiral.test", "!dm:spiral.test"),
        )
        presenter(registry).test {
            assertThat(expectMostRecentItem().heldCall).isNull()
        }
    }

    @Test
    fun `a ring during the call is a banner, Decline declines it and Accept hands it to the screen to answer`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        registry.waitingRing.value = WaitingRing("ring", "Marta", null, isVideo = false)
        val answered = mutableListOf<String>()
        presenter(registry, onAnswerWaiting = { answered += it }).test {
            val state = expectMostRecentItem()
            assertThat(state.waitingRing?.title).isEqualTo("Marta")
            state.eventSink(CallScreenEvent.DeclineWaiting)
            state.eventSink(CallScreenEvent.AnswerWaiting)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(registry.declined).containsExactly("ring")
        assertThat(answered).containsExactly("ring")
    }

    @Test
    fun `an ended call's screen shows no banner`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.ENDED, end = CallEnd.RemoteEnded))
        registry.waitingRing.value = WaitingRing("ring", "Marta", null, isVideo = false)
        presenter(registry).test {
            assertThat(expectMostRecentItem().waitingRing).isNull()
        }
    }

    // endregion

    // region C4: a 1:1 peer's picture the SFU paused keeps the stage, veiled, and the call stays a video call (iOS G10)

    @Test
    fun `a 1-1 peer's paused picture keeps the stage with its veil, and with my camera off the call stays a video call`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = true))
        presenter(registry).test {
            val state = consumeItemsUntilTimeout().last()
            assertThat(state.remoteVideo).isEqualTo(MIRA_PICTURE)
            assertThat(state.isRemoteVideoPaused).isTrue()
            assertThat(state.localVideo).isNull()
            assertThat(state.isVideoLive).isTrue()
            assertThat(state.canPip()).isTrue()
        }
    }

    @Test
    fun `a 1-1 peer's paused picture keeps the stage beside my own camera`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = true, isMyCameraOn = true))
        presenter(registry).test {
            val state = consumeItemsUntilTimeout().last()
            assertThat(state.remoteVideo).isEqualTo(MIRA_PICTURE)
            assertThat(state.isRemoteVideoPaused).isTrue()
            assertThat(state.localVideo?.isLocal).isTrue()
            assertThat(state.isVideoLive).isTrue()
        }
    }

    @Test
    fun `when the stream resumes the same picture stays, the veil goes, and the avatar never shows in between`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = true))
        presenter(registry).test {
            assertThat(consumeItemsUntilTimeout().last().isRemoteVideoPaused).isTrue()
            registry.put(direct(isPaused = false))
            val after = consumeItemsUntilTimeout()
            assertThat(after.map { it.remoteVideo }.distinct()).containsExactly(MIRA_PICTURE)
            assertThat(after.last().isRemoteVideoPaused).isFalse()
        }
    }

    @Test
    fun `a 1-1 peer with the camera off is their avatar, never said paused`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = false, isPeerCameraOn = false))
        presenter(registry).test {
            val state = consumeItemsUntilTimeout().last()
            assertThat(state.remoteVideo).isNull()
            assertThat(state.isRemoteVideoPaused).isFalse()
            assertThat(state.isVideoLive).isFalse()
        }
    }

    @Test
    fun `a call that ends while the peer's picture is paused shows no picture and no veil`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = true))
        presenter(registry).test {
            consumeItemsUntilTimeout()
            registry.put(direct(isPaused = true, end = CallEnd.RemoteEnded))
            val ended = consumeItemsUntilTimeout().first { it.isOver }
            assertThat(ended.remoteVideo).isNull()
            assertThat(ended.isRemoteVideoPaused).isFalse()
            assertThat(ended.isVideoLive).isFalse()
        }
    }

    // endregion

    // region A 1:1 peer whose media can't be decrypted is said, not left as silence (RELEASE-1.0.5, parity with the iPhone)

    @Test
    fun `a 1-1 peer without a key in an encrypted call is said to be waiting for encryption, until the key comes`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = false, isPeerCameraOn = false, isRoomEncrypted = true, doesPeerHaveKeys = false))
        presenter(registry).test {
            assertThat(consumeItemsUntilTimeout().last().isPeerWaitingForKeys).isTrue()
            registry.put(direct(isPaused = false, isPeerCameraOn = false, isRoomEncrypted = true, doesPeerHaveKeys = true))
            assertThat(consumeItemsUntilTimeout().last().isPeerWaitingForKeys).isFalse()
        }
    }

    @Test
    fun `a peer whose frames stopped decrypting after a key is said to be waiting for encryption`() = runTest {
        assertThat(waiting(keys(failedAfterKey = true))).isTrue()
    }

    @Test
    fun `an assistant that joined a person's call waiting for its key says nothing over the person, heard fine`() = runTest {
        assertThat(waiting(keys(assistantHasKey = false))).isFalse()
        assertThat(waiting(keys(peerHasKey = false, assistantHasKey = true))).isTrue()
    }

    @Test
    fun `in a call with one's assistant the assistant is the peer`() = runTest {
        assertThat(waiting(keys(peerIsAssistant = true, peerHasKey = false), scope = CallScope.ASSISTANT)).isTrue()
        assertThat(waiting(keys(peerIsAssistant = true, peerHasKey = true), scope = CallScope.ASSISTANT)).isFalse()
    }

    @Test
    fun `a group never says it on the call's status, its seats do`() = runTest {
        assertThat(waiting(keys(peerHasKey = false), scope = CallScope.GROUP)).isFalse()
    }

    @Test
    fun `nothing is said while the call isn't connected, nor in an unencrypted room`() = runTest {
        listOf(CallState.RINGING, CallState.CONNECTING, CallState.ON_HOLD, CallState.RECONNECTING).forEach { state ->
            assertThat(waiting(keys(peerHasKey = false, state = state))).isFalse()
        }
        assertThat(waiting(keys(peerHasKey = false, isRoomEncrypted = false))).isFalse()
    }

    @Test
    fun `a 1-1 call that ends while the peer waits for a key says nothing of it`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = false, isPeerCameraOn = false, isRoomEncrypted = true, doesPeerHaveKeys = false, end = CallEnd.RemoteEnded))
        presenter(registry).test {
            assertThat(consumeItemsUntilTimeout().last().isPeerWaitingForKeys).isFalse()
        }
    }

    // endregion

    private fun presenter(
        registry: FakeCallRegistry = FakeCallRegistry(),
        startAlert: MutableStateFlow<CallAlert?> = MutableStateFlow(null),
        audio: FakeCallAudio = FakeCallAudio(CallLog()),
        hasCamera: Boolean = true,
        clock: () -> Long = { 0L },
        onEndWhileStarting: () -> Unit = {},
        onAnswerWaiting: (String) -> Unit = {},
    ) = CallScreenPresenter(
        callId = MutableStateFlow(if (registry.calls.value.isEmpty() && startAlert.value == null) null else CALL),
        startAlert = startAlert,
        registry = registry,
        audio = audio,
        clock = clock,
        hasCameraPermission = { hasCamera },
        onEndWhileStarting = onEndWhileStarting,
        onAnswerWaiting = onAnswerWaiting,
    )

    private fun session(state: CallState, end: CallEnd? = null, connectedAtMs: Long? = null) =
        CallSessionState.INITIAL.copy(state = state, end = end, connectedAtMs = connectedAtMs, isMicrophoneEnabled = true)

    /** A connected 1:1 with Mira, her camera's picture [isPaused] by the SFU. */
    private fun direct(
        isPaused: Boolean,
        isPeerCameraOn: Boolean = true,
        isMyCameraOn: Boolean = false,
        end: CallEnd? = null,
        isRoomEncrypted: Boolean = false,
        doesPeerHaveKeys: Boolean = true,
    ): CallSessionState {
        val mira = TransportParticipant(MIRA_IDENTITY, isCameraEnabled = isPeerCameraOn)
        val tracks = listOf(
            TransportTrack(
                MIRA_IDENTITY,
                name = "camera",
                isSubscribed = true,
                kind = TrackKind.VIDEO,
                trackId = MIRA_PICTURE.trackId,
                source = TrackSource.CAMERA,
                isStreamPaused = isPaused,
            )
        ).takeIf { isPeerCameraOn }.orEmpty()
        val derived = derive(
            DerivationInputs(
                memberships = listOf(CallMembership(ME, "PHONE", ME_IDENTITY), CallMembership(MIRA, "PIXEL", MIRA_IDENTITY)),
                transportParticipants = listOf(mira),
                transportTracks = tracks,
                transportLocalIdentity = ME_IDENTITY,
                ownIdentity = ME_IDENTITY,
                isCameraEnabled = isMyCameraOn,
                isRoomEncrypted = isRoomEncrypted,
                identitiesWithKeys = if (doesPeerHaveKeys) setOf(MIRA_IDENTITY) else emptySet(),
            )
        )
        return CallSessionState.INITIAL.copy(
            state = CallState.CONNECTED,
            end = end,
            connectedAtMs = 0,
            derived = derived,
            isMicrophoneEnabled = true,
            isCameraEnabled = isMyCameraOn,
        )
    }

    private suspend fun waiting(state: CallSessionState, scope: CallScope = CallScope.DIRECT): Boolean {
        val registry = FakeCallRegistry()
        registry.put(state, encrypted = true, scope = scope)
        var result = false
        presenter(registry).test { result = consumeItemsUntilTimeout().last().isPeerWaitingForKeys }
        return result
    }

    /** An encrypted call with one peer, a person or one's assistant, and maybe an assistant that joined a person's call. */
    private fun keys(
        state: CallState = CallState.CONNECTED,
        isRoomEncrypted: Boolean = true,
        peerIsAssistant: Boolean = false,
        peerHasKey: Boolean = true,
        failedAfterKey: Boolean = false,
        assistantHasKey: Boolean? = null,
    ): CallSessionState {
        val peer = if (peerIsAssistant) ASSISTANT_IDENTITY else MIRA_IDENTITY
        val joined = ASSISTANT_IDENTITY.takeIf { assistantHasKey != null && !peerIsAssistant }
        val participants = listOfNotNull(
            TransportParticipant(peer, isAgent = peerIsAssistant),
            joined?.let { TransportParticipant(it, isAgent = true) },
        )
        val memberships = listOfNotNull(
            CallMembership(ME, "PHONE", ME_IDENTITY),
            if (peerIsAssistant) CallMembership(ASSISTANT, "AGENT", ASSISTANT_IDENTITY) else CallMembership(MIRA, "PIXEL", MIRA_IDENTITY),
            joined?.let { CallMembership(ASSISTANT, "AGENT", it) },
        )
        val derived = derive(
            DerivationInputs(
                memberships = memberships,
                transportParticipants = participants,
                transportLocalIdentity = ME_IDENTITY,
                ownIdentity = ME_IDENTITY,
                isRoomEncrypted = isRoomEncrypted,
                identitiesWithKeys = setOfNotNull(peer.takeIf { peerHasKey }, joined.takeIf { assistantHasKey == true }),
                identitiesWithEncryptionFailure = setOfNotNull(peer.takeIf { failedAfterKey }),
            )
        )
        return CallSessionState.INITIAL.copy(state = state, connectedAtMs = 0, derived = derived, isMicrophoneEnabled = true)
    }

    private companion object {
        const val CALL = PRESENTER_CALL
        const val ME = "@me:spiral.md"
        const val MIRA = "@mira:spiral.md"
        const val ME_IDENTITY = "$ME:PHONE"
        const val MIRA_IDENTITY = "$MIRA:PIXEL"
        const val ASSISTANT = "@assistant-me:spiral.md"
        const val ASSISTANT_IDENTITY = "$ASSISTANT:AGENT"
        val MIRA_PICTURE = VideoSource(MIRA_IDENTITY, "TR_mira", isLocal = false, source = TrackSource.CAMERA)
        const val SECOND_CALL = "call-2"
    }
}
