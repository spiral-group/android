/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallMembership
import io.element.android.features.spiralcall.core.CallParticipant
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.DerivationInputs
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.core.derive
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.registry.FakeCallSessions
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.OWN_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.PEER_IDENTITY
import io.element.android.features.spiralcall.impl.session.PEER_MEMBERSHIP
import io.element.android.features.spiralcall.impl.session.RingRefusal
import io.element.android.features.spiralcall.impl.session.RingRefusals
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportException
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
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
    fun `a person who joined one's assistant's call is counted in it`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(keys(peerIsAssistant = false, assistantHasKey = true), scope = CallScope.ASSISTANT)
        presenter(registry).test {
            assertThat(consumeItemsUntilTimeout().last().status).isEqualTo(CallStatus.Present(people = 2, agents = 1))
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
    fun `a refused ring names the person and waits for the decision, however long`() = runTest {
        val mira = UserId("@mira:spiral.test")
        val reasons = mapOf(
            RingRefusal(mira, insecureDevices = null) to CallAlert.RingRefused.Reason.IDENTITY_RESET,
            RingRefusal(mira, listOf(DeviceId("NEW"))) to CallAlert.RingRefused.Reason.THEIR_DEVICE,
            RingRefusal(UserId("@me:spiral.test"), listOf(DeviceId("OLD"))) to CallAlert.RingRefused.Reason.OWN_DEVICE,
            // One's own identity named by Rust is the own-device case too: nothing to withdraw from here
            RingRefusal(UserId("@me:spiral.test"), insecureDevices = null) to CallAlert.RingRefused.Reason.OWN_DEVICE,
        )
        for ((refusal, reason) in reasons) {
            val registry = FakeCallRegistry()
            registry.put(refused(refusal))
            presenter(registry).test {
                assertThat(awaitItem().alert).isEqualTo(CallAlert.RingRefused(reason, name = "Mira"))
                testScheduler.advanceTimeBy(60_000)
                expectNoEvents()
            }
        }
    }

    @Test
    fun `a group's refused ring names the person as the room does`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(refused(RingRefusal(UserId("@olena:spiral.test"), listOf(DeviceId("NEW")))), scope = CallScope.GROUP)
        val members = CallMembers { _, _ -> flowOf(mapOf("@olena:spiral.test" to MemberProfile("Olena", null))) }
        presenter(registry, members = members).test {
            skipItems(1)
            assertThat(awaitItem().alert).isEqualTo(CallAlert.RingRefused(CallAlert.RingRefused.Reason.THEIR_DEVICE, name = "Olena"))
        }
    }

    @Test
    fun `calling anyway sets that person aside once, then places the same call again`() = runTest {
        val refusal = RingRefusal(UserId("@mira:spiral.test"), listOf(DeviceId("NEW")))
        val registry = FakeCallRegistry()
        registry.put(refused(refusal))
        val setAside = CompletableDeferred<Result<Unit>>()
        val asked = mutableListOf<RingRefusal>()
        val placed = mutableListOf<CallSnapshot>()
        val refusals = RingRefusals { _, _, asking ->
            asked += asking
            setAside.await()
        }
        presenter(registry, refusals = refusals, onCallAgain = placed::add).test {
            val state = awaitItem()
            state.eventSink(CallScreenEvent.CallAnyway)
            runCurrent()
            state.eventSink(CallScreenEvent.CallAnyway)
            runCurrent()
            assertThat(placed).isEmpty()
            setAside.complete(Result.success(Unit))
            runCurrent()
            assertThat(asked).containsExactly(refusal)
            assertThat(placed).containsExactly(registry.calls.value.getValue(CALL))
            cancelAndIgnoreRemainingEvents()
        }
    }

    // D9's review: a tap on «Call anyway» the screen is acting on shows on the button, which takes no second tap meanwhile
    @Test
    fun `Call anyway is busy while the refused person is set aside`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(refused(RingRefusal(UserId("@mira:spiral.test"), listOf(DeviceId("NEW")))))
        val setAside = CompletableDeferred<Result<Unit>>()
        presenter(registry, refusals = { _, _, _ -> setAside.await() }).test {
            val state = awaitItem()
            assertThat(state.isCallAnywayBusy).isFalse()
            state.eventSink(CallScreenEvent.CallAnyway)
            assertThat(awaitItem().isCallAnywayBusy).isTrue()
            setAside.complete(Result.success(Unit))
            assertThat(awaitItem().isCallAnywayBusy).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a notice's Call anyway is busy while its tap waits for the account's check, and only then`() = runTest {
        val notice = EndNotice(
            "refused",
            SessionId("@me:spiral.test"),
            RoomId("!dm:spiral.test"),
            CallMedia.AUDIO,
            "Mira",
            CallAlert.RingRefused(CallAlert.RingRefused.Reason.THEIR_DEVICE, "Mira"),
        )
        val waiting = MutableStateFlow(false)
        val asked = mutableListOf<EndNotice>()
        presenter(endNotice = MutableStateFlow(notice), isNoticeTapWaiting = waiting, onCallAgainFromNotice = asked::add).test {
            val state = awaitItem()
            assertThat(state.alert).isEqualTo(notice.alert)
            assertThat(state.isCallAnywayBusy).isFalse()
            state.eventSink(CallScreenEvent.CallAnyway)
            assertThat(asked).containsExactly(notice)
            // The screen remembers the tap until the check passes
            waiting.value = true
            assertThat(awaitItem().isCallAnywayBusy).isTrue()
            waiting.value = false
            assertThat(awaitItem().isCallAnywayBusy).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `one's own unverified device or own identity is never accepted from the call`() = runTest {
        for (own in listOf(RingRefusal(UserId("@me:spiral.test"), listOf(DeviceId("OLD"))), RingRefusal(UserId("@me:spiral.test"), null))) {
            val registry = FakeCallRegistry()
            registry.put(refused(own))
            val placed = mutableListOf<CallSnapshot>()
            presenter(registry, refusals = RingRefusals { _, _, _ -> error("Nobody is set aside") }, onCallAgain = placed::add).test {
                awaitItem().eventSink(CallScreenEvent.CallAnyway)
                runCurrent()
                assertThat(placed).isEmpty()
                expectNoEvents()
            }
        }
    }

    @Test
    fun `a person who couldn't be set aside isn't called again, and the failure is said`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(refused(RingRefusal(UserId("@mira:spiral.test"), insecureDevices = null)))
        val placed = mutableListOf<CallSnapshot>()
        presenter(registry, onCallAgain = placed::add).test {
            awaitItem().eventSink(CallScreenEvent.CallAnyway)
            runCurrent()
            assertThat(expectMostRecentItem().alert).isEqualTo(CallAlert.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL))
            assertThat(placed).isEmpty()
            testScheduler.advanceTimeBy(3_001)
            assertThat(expectMostRecentItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `a ring whose keys weren't shared is said until it is closed`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.ENDED, end = CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED)))
        presenter(registry).test {
            val state = awaitItem()
            assertThat(state.alert).isEqualTo(CallAlert.Failed(CallFailure.RING_KEYS_NOT_SHARED))
            testScheduler.advanceTimeBy(60_000)
            expectNoEvents()
            state.eventSink(CallScreenEvent.DismissAlert)
            assertThat(awaitItem().shouldClose).isTrue()
        }
    }

    @Test
    fun `not calling a refused person leaves the screen, with nobody set aside`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(refused(RingRefusal(UserId("@mira:spiral.test"), insecureDevices = null)))
        presenter(registry, refusals = RingRefusals { _, _, _ -> error("Nobody is set aside") }).test {
            awaitItem().eventSink(CallScreenEvent.DismissAlert)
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
            languages = FakeCallLanguages(),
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
            languages = FakeCallLanguages(),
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
            languages = FakeCallLanguages(),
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

    // One rule with iPhone, 2026-12-28: whoever has just said no reads nothing more; a tap that the system no longer asks about says where the access is
    @Test
    fun `a tap on the camera's button asks, and says its access is off only when the system answers without a question`() = runTest {
        // Whether the system says «refused before»: at the tap, and after the answer
        val answers = listOf(
            Triple(false, true, null),
            Triple(true, false, null),
            Triple(true, true, null),
            Triple(false, false, CallAlert.CameraDenied),
        )
        for ((before, after, told) in answers) {
            val registry = FakeCallRegistry()
            registry.put(session(CallState.CONNECTED))
            var isRefused = before
            presenter(registry, hasCamera = false, isCameraRefused = { isRefused }).test {
                awaitItem().eventSink(CallScreenEvent.ToggleCamera)
                val asking = consumeItemsUntilTimeout().last()
                assertThat(asking.isCameraPermissionRequested).isTrue()
                isRefused = after
                asking.eventSink(CallScreenEvent.CameraPermission(isGranted = false))
                val answered = consumeItemsUntilTimeout().last()
                assertThat(answered.isCameraPermissionRequested).isFalse()
                assertWithMessage("$before $after").that(answered.alert).isEqualTo(told)
            }
        }
    }

    // Found on the staging walk, 2026-12-24: the microphone allowed in an earlier voice call, the camera never asked for
    @Test
    fun `a video call on without its camera as nobody asked for it asks, and says nothing of a broken one`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
        var isAllowed = false
        presenter(registry, hasCameraPermission = { isAllowed }).test {
            val shown = consumeItemsUntilTimeout()
            assertThat(shown.mapNotNull { it.alert }).isEmpty()
            assertThat(shown.last().isCameraPermissionRequested).isTrue()
            // The person allowed it; the call goes on changing under the dialog before its answer is told
            isAllowed = true
            registry.put(session(CallState.CONNECTED, connectedAtMs = 1).copy(didDowngradeToAudio = true))
            assertThat(consumeItemsUntilTimeout().mapNotNull { it.alert }).isEmpty()
            shown.last().eventSink(CallScreenEvent.CameraPermission(isGranted = true))
            val granted = consumeItemsUntilTimeout()
            assertThat(granted.mapNotNull { it.alert }).isEmpty()
            assertThat(granted.last().isCameraPermissionRequested).isFalse()
        }
    }

    @Test
    fun `refused, the camera is asked for once, and only a later tap that the system answers by itself says where to turn it on`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
        var isRefused = false
        presenter(registry, hasCamera = false, isCameraRefused = { isRefused }).test {
            val asking = consumeItemsUntilTimeout().last()
            isRefused = true
            asking.eventSink(CallScreenEvent.CameraPermission(isGranted = false))
            val refused = consumeItemsUntilTimeout()
            assertThat(refused.mapNotNull { it.alert }).isEmpty()
            assertThat(refused.last().isCameraPermissionRequested).isFalse()
            // Refused for good in the system's Settings meanwhile
            isRefused = false
            refused.last().eventSink(CallScreenEvent.ToggleCamera)
            consumeItemsUntilTimeout().last().eventSink(CallScreenEvent.CameraPermission(isGranted = false))
            val denied = consumeItemsUntilTimeout().last()
            assertThat(denied.alert).isEqualTo(CallAlert.CameraDenied)
            denied.eventSink(CallScreenEvent.DismissAlert)
            assertThat(consumeItemsUntilTimeout().last().alert).isNull()
        }
    }

    // Seen on the staging walk, 2026-12-24: back from the bar, the camera refused in this call was asked for again and said to be off again
    @Test
    fun `once refused, in this call or before it, the camera is neither asked for nor said again by a screen made anew for the call`() = runTest {
        for (isAsked in listOf(true, false)) {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessions = FakeCallSessions(this, dispatcher, FakeCallAudio(CallLog()))
            sessions.setCamera = { throw TransportException.CameraUnavailable("not allowed") }
            val session = checkNotNull(
                sessions.open(CALL, A_SESSION_ID, A_ROOM_ID, CallMedia.VIDEO, isAnswer = true, CoroutineScope(SupervisorJob() + dispatcher))
            ).session
            session.start()
            runCurrent()
            assertThat(session.state.value.didDowngradeToAudio).isTrue()
            val registry = FakeCallRegistry()
            registry.session = session
            registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
            presenter(registry, hasCamera = false, isCameraRefused = { !isAsked }).test {
                val shown = consumeItemsUntilTimeout().last()
                assertThat(shown.isCameraPermissionRequested).isEqualTo(isAsked)
                if (isAsked) shown.eventSink(CallScreenEvent.CameraPermission(isGranted = false))
                cancelAndIgnoreRemainingEvents()
            }
            registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = session.state.value.didDowngradeToAudio))
            // Refused twice, Android no longer says that it was refused: only the call knows
            presenter(registry, hasCamera = false, isCameraRefused = { !isAsked }).test {
                val again = consumeItemsUntilTimeout()
                assertThat(again.any { it.isCameraPermissionRequested || it.alert != null }).isFalse()
            }
        }
    }

    @Test
    fun `hung up while the camera's question stands, its answer says nothing over the end`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
        presenter(registry, hasCamera = false).test {
            val asking = consumeItemsUntilTimeout().last()
            assertThat(asking.isCameraPermissionRequested).isTrue()
            registry.put(session(CallState.ENDED, end = CallEnd.UserHungUp).copy(didDowngradeToAudio = true))
            asking.eventSink(CallScreenEvent.CameraPermission(isGranted = false))
            val after = consumeItemsUntilTimeout()
            assertThat(after.mapNotNull { it.alert }).isEmpty()
            assertThat(after.last().shouldClose).isTrue()
        }
    }

    // The camera is never turned on in a call that didn't ask for it (review, 2026-12-24)
    @Test
    fun `the camera's question answered over another call turns nothing on there and says nothing`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sessions = FakeCallSessions(this, dispatcher, FakeCallAudio(CallLog()))
        val session = checkNotNull(
            sessions.open(CALL, A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = true, CoroutineScope(SupervisorJob() + dispatcher))
        ).session
        session.start()
        runCurrent()
        registry.session = session
        presenter(registry).test {
            val voice = consumeItemsUntilTimeout().last()
            voice.eventSink(CallScreenEvent.CameraPermission(isGranted = true))
            voice.eventSink(CallScreenEvent.CameraPermission(isGranted = false))
            runCurrent()
            assertThat(consumeItemsUntilTimeout().mapNotNull { it.alert }).isEmpty()
            assertThat(session.state.value.isCameraOn).isFalse()
        }
    }

    @Test
    fun `a camera refused before the call is neither asked for nor spoken of by itself, also once it is allowed in Settings`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
        var isAllowed = false
        presenter(registry, hasCameraPermission = { isAllowed }, isCameraRefused = { !isAllowed }).test {
            assertThat(consumeItemsUntilTimeout().any { it.isCameraPermissionRequested || it.alert != null }).isFalse()
            // Nobody tried the camera since: «The camera could not start» would be untrue
            isAllowed = true
            registry.put(session(CallState.CONNECTED, connectedAtMs = 1).copy(didDowngradeToAudio = true))
            assertThat(consumeItemsUntilTimeout().any { it.isCameraPermissionRequested || it.alert != null }).isFalse()
        }
    }

    @Test
    fun `on the lock screen the camera is asked for only once the phone is unlocked, and not after the call`() = runTest {
        val registry = FakeCallRegistry()
        val isUnlocked = MutableStateFlow(false)
        registry.put(session(CallState.CONNECTED).copy(didDowngradeToAudio = true))
        presenter(registry, hasCamera = false, isUnlocked = isUnlocked).test {
            val locked = consumeItemsUntilTimeout()
            assertThat(locked.any { it.isCameraPermissionRequested || it.alert != null }).isFalse()
            isUnlocked.value = true
            assertThat(consumeItemsUntilTimeout().last().isCameraPermissionRequested).isTrue()
        }
        registry.put(session(CallState.ENDED, end = CallEnd.UserHungUp).copy(didDowngradeToAudio = true))
        presenter(registry, hasCamera = false).test {
            assertThat(consumeItemsUntilTimeout().any { it.isCameraPermissionRequested || it.alert != null }).isFalse()
        }
    }

    @Test
    fun `a held video call's camera button shows it on, with no picture sent, and a tap turns it off`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(direct(isPaused = false).copy(state = CallState.ON_HOLD, isCameraOn = true, isCameraEnabled = false))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sessions = FakeCallSessions(this, dispatcher, FakeCallAudio(CallLog()))
        val session = checkNotNull(
            sessions.open(CALL, A_SESSION_ID, A_ROOM_ID, CallMedia.VIDEO, isAnswer = false, CoroutineScope(SupervisorJob() + dispatcher))
        ).session
        session.start()
        runCurrent()
        // Answered: a ring would run out while the screen is waited for
        sessions.rtcs.getValue(CALL).send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        sessions.transports.getValue(CALL).run {
            participants = listOf(TransportParticipant(PEER_IDENTITY))
            send(TransportEvent.Changed)
        }
        runCurrent()
        assertThat(session.state.value.state).isEqualTo(CallState.CONNECTED)
        assertThat(session.state.value.isCameraOn).isTrue()
        registry.session = session
        // Without the permission, as only turning it on asks for that
        presenter(registry, hasCamera = false).test {
            val held = consumeItemsUntilTimeout().last()
            assertThat(held.isCameraOn).isTrue()
            assertThat(held.localVideo).isNull()
            held.eventSink(CallScreenEvent.ToggleCamera)
            assertThat(consumeItemsUntilTimeout().any { it.isCameraPermissionRequested }).isFalse()
            runCurrent()
            assertThat(session.state.value.isCameraOn).isFalse()
            assertThat(sessions.transports.getValue(CALL).isCameraEnabled).isFalse()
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
            languages = FakeCallLanguages(),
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
            assertThat(consumeItemsUntilTimeout().last().peerNote).isEqualTo(SeatNote.WAITING_FOR_KEYS)
            registry.put(direct(isPaused = false, isPeerCameraOn = false, isRoomEncrypted = true, doesPeerHaveKeys = true))
            assertThat(consumeItemsUntilTimeout().last().peerNote).isNull()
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
            assertThat(consumeItemsUntilTimeout().last().peerNote).isNull()
        }
    }

    // endregion

    private fun presenter(
        registry: FakeCallRegistry = FakeCallRegistry(),
        startAlert: MutableStateFlow<CallAlert?> = MutableStateFlow(null),
        audio: FakeCallAudio = FakeCallAudio(CallLog()),
        hasCamera: Boolean = true,
        hasCameraPermission: () -> Boolean = { hasCamera },
        isCameraRefused: () -> Boolean = { false },
        isUnlocked: MutableStateFlow<Boolean> = MutableStateFlow(true),
        clock: () -> Long = { 0L },
        onEndWhileStarting: () -> Unit = {},
        onAnswerWaiting: (String) -> Unit = {},
        members: CallMembers = CallMembers { _, _ -> flowOf(emptyMap()) },
        refusals: RingRefusals = RingRefusals { _, _, _ -> Result.failure(IllegalStateException()) },
        onCallAgain: (CallSnapshot) -> Unit = {},
        endNotice: MutableStateFlow<EndNotice?> = MutableStateFlow(null),
        isNoticeTapWaiting: MutableStateFlow<Boolean> = MutableStateFlow(false),
        onCallAgainFromNotice: (EndNotice) -> Unit = {},
        languages: CallLanguages = FakeCallLanguages(),
        assistant: OwnAssistant? = null,
    ) = CallScreenPresenter(
        callId = MutableStateFlow(if (registry.calls.value.isEmpty() && startAlert.value == null) null else CALL),
        startAlert = startAlert,
        registry = registry,
        audio = audio,
        clock = clock,
        hasCameraPermission = hasCameraPermission,
        isCameraRefused = isCameraRefused,
        isUnlocked = isUnlocked,
        onEndWhileStarting = onEndWhileStarting,
        onAnswerWaiting = onAnswerWaiting,
        members = members,
        refusals = refusals,
        onCallAgain = onCallAgain,
        endNotice = endNotice,
        isNoticeTapWaiting = isNoticeTapWaiting,
        onCallAgainFromNotice = onCallAgainFromNotice,
        languages = languages,
        assistant = assistant,
    )

    private fun refused(refusal: RingRefusal) =
        session(CallState.ENDED, end = CallEnd.Failed(CallFailure.RING_REFUSED)).copy(ringRefusal = refusal)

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
                isEncrypted = true,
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
            isCameraOn = isMyCameraOn,
        )
    }

    private suspend fun waiting(state: CallSessionState, scope: CallScope = CallScope.DIRECT): Boolean {
        val registry = FakeCallRegistry()
        registry.put(state, encrypted = true, scope = scope)
        var result = false
        presenter(registry).test { result = consumeItemsUntilTimeout().last().peerNote == SeatNote.WAITING_FOR_KEYS }
        return result
    }

    @Test
    fun `a 1-1 person's microphone off, hold and lost link are told apart, and none of them once the call is over`() = runTest {
        suspend fun peer(
            isPeerAgent: Boolean = false,
            scope: CallScope = CallScope.DIRECT,
            end: CallEnd? = null,
            change: (CallParticipant) -> CallParticipant,
        ): Pair<SeatNote?, Boolean> {
            val registry = FakeCallRegistry()
            val call = if (isPeerAgent) keys(peerIsAssistant = true) else direct(isPaused = false, isPeerCameraOn = false, end = end)
            val derived = checkNotNull(call.derived)
            registry.put(call.copy(derived = derived.copy(participants = derived.participants.map { if (it.isLocal) it else change(it) })), scope = scope)
            var result: Pair<SeatNote?, Boolean> = null to false
            presenter(registry).test { result = consumeItemsUntilTimeout().last().let { it.peerNote to it.isPeerMuted } }
            return result
        }
        assertThat(peer { it.copy(isAudioEnabled = true) }).isEqualTo(null to false)
        assertThat(peer { it.copy(isAudioEnabled = false) }).isEqualTo(null to true)
        // A hold mutes too, and says so itself; whoever has no media on the call yet, or lost it, didn't mute themselves
        assertThat(peer { it.copy(isAudioEnabled = false, isOnHold = true) }).isEqualTo(SeatNote.ON_HOLD to false)
        assertThat(peer { it.copy(isAudioEnabled = false, isReconnecting = true) }).isEqualTo(SeatNote.RECONNECTING to false)
        assertThat(peer { it.copy(isAudioEnabled = false, mediaState = CallParticipant.MediaState.CONNECTING) }).isEqualTo(SeatNote.CONNECTING to false)
        assertThat(peer(end = CallEnd.RemoteEnded) { it.copy(isAudioEnabled = false) }).isEqualTo(null to false)
        assertThat(peer(end = CallEnd.RemoteEnded) { it.copy(isOnHold = true) }).isEqualTo(null to false)
        // A group's seats say it themselves; an assistant doesn't mute itself
        assertThat(peer(scope = CallScope.GROUP) { it.copy(isAudioEnabled = false) }).isEqualTo(null to false)
        assertThat(peer(isPeerAgent = true, scope = CallScope.ASSISTANT) { it.copy(isAudioEnabled = false) }).isEqualTo(null to false)
    }

    // Whose voice the stage draws; the room's id, which its picture goes by, is nobody's voice
    @Test
    fun `the stage is the person's, else the assistant's the call is with, from when they are here to its end, and a group has none`() = runTest {
        suspend fun peerOf(vararg states: CallSessionState, scope: CallScope = CallScope.DIRECT): CallPeer? {
            val registry = FakeCallRegistry()
            registry.put(states.first(), scope = scope)
            var last: CallScreenState? = null
            presenter(registry).test {
                for (next in states) {
                    registry.put(next, scope = scope)
                    last = consumeItemsUntilTimeout().lastOrNull() ?: last
                }
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(last!!.ownUserId).isEqualTo("@me:spiral.test")
            return last!!.peer
        }
        val mira = CallPeer(MIRA, isAgent = false)
        val nobody = session(CallState.RECONNECTING)
        assertThat(peerOf(session(CallState.RINGING))).isNull()
        assertThat(peerOf(keys())).isEqualTo(mira)
        assertThat(peerOf(keys(assistantHasKey = true))).isEqualTo(mira)
        // A link that dropped has nobody in the call for a moment
        assertThat(peerOf(keys(), nobody)).isEqualTo(mira)
        assertThat(peerOf(keys(peerIsAssistant = true), scope = CallScope.ASSISTANT)).isEqualTo(CallPeer(ASSISTANT, isAgent = true))
        assertThat(peerOf(keys(peerIsAssistant = true), keys(assistantHasKey = true), scope = CallScope.ASSISTANT)).isEqualTo(mira)
        assertThat(peerOf(keys(), scope = CallScope.GROUP)).isNull()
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
                agents = setOfNotNull(ASSISTANT.takeIf { peerIsAssistant || joined != null }),
            )
        )
        val party = SpiralCallParty(agents = listOfNotNull(ASSISTANT.takeIf { peerIsAssistant }))
        return CallSessionState.INITIAL.copy(state = state, connectedAtMs = 0, derived = derived, party = party, isMicrophoneEnabled = true)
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
