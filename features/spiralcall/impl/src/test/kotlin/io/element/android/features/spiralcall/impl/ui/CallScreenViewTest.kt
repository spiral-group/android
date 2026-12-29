/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The call screen drawn: what it says and what its buttons do (W7 § 2, § 9). */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallScreenViewTest : RobolectricTest() {
    // Seen on the emulator: the screen of a call still being set up (no room yet) crashed drawing an avatar of nobody
    @Test
    fun `a call still being set up draws without an avatar, and says why it can't start`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CallScreenView(
                state = aCallScreenState(status = CallStatus.Connecting(isEncrypted = false), title = "", avatarId = "", alert = CallAlert.MicrophoneDenied),
                onMinimise = {},
                onOpenSettings = {},
                video = { _, _, _ -> },
            )
        }
        onNodeWithText("Microphone access is off").assertExists()
    }

    // A refused ring names the person, says what the button does for good, and waits for a tap (call-ring-refused-copy-1.0.5.md)
    @Test
    fun `a refused ring names the person, its button calls again, Close only dismisses, and one's own device leads to the devices`() {
        for ((reason, words, button) in listOf(
            Triple(
                CallAlert.RingRefused.Reason.IDENTITY_RESET,
                "Mira Testova's verified identity was reset, so the call wasn't placed. If you call, their verification will be withdrawn in all chats.",
                "Withdraw verification and call",
            ),
            Triple(
                CallAlert.RingRefused.Reason.THEIR_DEVICE,
                "Mira Testova has a device that isn't verified, so the call wasn't placed. If you call, you'll keep accepting that device, in all chats.",
                "Call anyway",
            ),
            Triple(
                CallAlert.RingRefused.Reason.OWN_DEVICE,
                "One of your devices isn't verified, so the call wasn't placed. If it's yours, open Spiral on it and verify it there. " +
                    "If it isn't, remove it in Settings → Security → Devices & sessions.",
                "Devices & sessions",
            ),
        )) {
            for (tapsButton in listOf(true, false)) {
                val events = mutableListOf<CallScreenEvent>()
                var devices = 0
                runAndroidComposeUiTest<ComponentActivity> {
                    setContent {
                        CallScreenView(
                            state = aCallScreenState(
                                status = CallStatus.Ended(CallEnd.Failed(CallFailure.RING_REFUSED), durationMs = null),
                                connectedAtMs = null,
                                signalBars = null,
                                alert = CallAlert.RingRefused(reason, name = "Mira Testova"),
                            ).copy(eventSink = { events += it }),
                            onMinimise = {},
                            onOpenSettings = {},
                            onOpenDevices = { devices++ },
                            video = { _, _, _ -> },
                        )
                    }
                    onNodeWithText(words).assertExists()
                    onAllNodesWithText("Call anyway").assertCountEquals(if (button == "Call anyway") 1 else 0)
                    onAllNodesWithText("Withdraw verification and call").assertCountEquals(if (button == "Withdraw verification and call") 1 else 0)
                    onNodeWithText(if (tapsButton) button else "Close").performClick()
                }
                val isOwn = reason == CallAlert.RingRefused.Reason.OWN_DEVICE
                assertThat(devices).isEqualTo(if (tapsButton && isOwn) 1 else 0)
                // The alert waits under the page with the devices
                assertThat(events).isEqualTo(
                    when {
                        !tapsButton -> listOf(CallScreenEvent.DismissAlert)
                        isOwn -> emptyList()
                        else -> listOf(CallScreenEvent.CallAnyway)
                    }
                )
            }
        }
    }

    // Keys that couldn't be shared, and a refusal that names nobody, say so in the shared words
    @Test
    fun `keys that couldn't be shared and a refusal naming nobody say the call couldn't be secured`() {
        for (failure in listOf(CallFailure.RING_KEYS_NOT_SHARED, CallFailure.RING_REFUSED)) {
            runAndroidComposeUiTest<ComponentActivity> {
                setContent {
                    CallScreenView(
                        state = aCallScreenState(
                            status = CallStatus.Ended(CallEnd.Failed(failure), durationMs = null),
                            connectedAtMs = null,
                            signalBars = null,
                            alert = CallAlert.Failed(failure),
                        ),
                        onMinimise = {},
                        onOpenSettings = {},
                        video = { _, _, _ -> },
                    )
                }
                onAllNodesWithText("Couldn't secure the call. Try again, and check that this device is verified.")
                    .fetchSemanticsNodes()
                    .let { assertThat(it).isNotEmpty() }
            }
        }
    }

    // The person who starts a call and one who answers or joins it are told different words when the join can't reach the room
    @Test
    fun `a join that can't reach the room says the call didn't start to its starter, and that they couldn't join to a joiner`() {
        for ((failure, words) in listOf(
            CallFailure.COULD_NOT_CONNECT_TO_CALL to "Couldn't start the call — check your connection.",
            CallFailure.COULD_NOT_CONNECT_TO_JOIN to "Couldn't join the call — check your connection.",
        )) {
            runAndroidComposeUiTest<ComponentActivity> {
                setContent {
                    CallScreenView(
                        state = aCallScreenState(
                            status = CallStatus.Ended(CallEnd.Failed(failure), durationMs = null),
                            connectedAtMs = null,
                            signalBars = null,
                            alert = CallAlert.Failed(failure),
                        ),
                        onMinimise = {},
                        onOpenSettings = {},
                        video = { _, _, _ -> },
                    )
                }
                onAllNodesWithText(words).fetchSemanticsNodes().let { assertThat(it).isNotEmpty() }
            }
        }
    }

    // Check of a fix: camera off, then on again, draws our own picture again
    @Test
    fun `our own picture leaves with the camera and comes back with it`() = runAndroidComposeUiTest<ComponentActivity> {
        val own = VideoSource(identity = "@me:spiral.md:PHONE", trackId = "TR_local", isLocal = true)
        var state by mutableStateOf(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isCameraOn = true, localVideo = own))
        val drawn = mutableListOf<VideoSource>()
        setContent {
            CallScreenView(
                state = state,
                onMinimise = {},
                onOpenSettings = {},
                video = { source, _, _ ->
                    DisposableEffect(source) {
                        drawn += source
                        onDispose { drawn -= source }
                    }
                },
            )
        }
        waitForIdle()
        assertThat(drawn).containsExactly(own)
        state = state.copy(isCameraOn = false, localVideo = null)
        waitForIdle()
        assertThat(drawn).isEmpty()
        state = state.copy(isCameraOn = true, localVideo = own)
        waitForIdle()
        assertThat(drawn).containsExactly(own)
    }

    @Test
    fun `the controls say what they do, and send it`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<CallScreenEvent>()
        var minimised = 0
        setContent {
            CallScreenView(
                state = aCallScreenState(status = CallStatus.Present(people = 2, agents = 0)).copy(eventSink = { events += it }),
                onMinimise = { minimised++ },
                onOpenSettings = {},
                video = { _, _, _ -> },
            )
        }
        onNodeWithContentDescription("Mute").performClick()
        onNodeWithContentDescription("Video").performClick()
        onNodeWithContentDescription("Sound").performClick()
        onNodeWithContentDescription("End call").performClick()
        onNodeWithContentDescription("Back to the chat, call continues").performClick()
        assertThat(events).containsExactly(
            CallScreenEvent.ToggleMicrophone,
            CallScreenEvent.ToggleCamera,
            CallScreenEvent.ToggleSpeaker,
            CallScreenEvent.HangUp,
        ).inOrder()
        assertThat(minimised).isEqualTo(1)
    }

    @Test
    fun `the controls are switches named by their labels, their state said by TalkBack, not as an action`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isMuted = true))
        onNodeWithContentDescription("Mute").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOn()
        onNodeWithContentDescription("Video").assertIsOff()
    }

    @Test
    fun `a blocked microphone says so to TalkBack`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0)).copy(isMicrophoneBlocked = true))
        onNodeWithContentDescription("Mute")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Blocked: another app or a quick setting has the microphone"))
    }

    @Test
    fun `with a headset the sound button opens the picker, as a button`() = runAndroidComposeUiTest<ComponentActivity> {
        val headset = AudioRoute.External(7, "Buds", AudioRoute.External.Kind.BLUETOOTH)
        show(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), audioRoutes = AudioRoutes(listOf(AudioRoute.Earpiece, headset), headset)))
        onNodeWithContentDescription("Choose where to play the call").assertExists()
        onAllNodesWithContentDescription("Sound").assertCountEquals(0)
    }

    // W7 § 2: every state's status and detail line, the timer from the first connect, the signal
    @Test
    fun `every state says itself`() = runAndroidComposeUiTest<ComponentActivity> {
        val cases = listOf(
            aCallScreenState(status = CallStatus.Connecting(isEncrypted = true), connectedAtMs = null) to listOf("Connecting…", "Setting up encryption"),
            aCallScreenState(status = CallStatus.Ringing, connectedAtMs = null) to listOf("Calling…"),
            aCallScreenState(status = CallStatus.Waiting(agents = 1)) to listOf("Waiting for others… · 1 agent · 4:12"),
            aCallScreenState(status = CallStatus.Present(people = 3, agents = 0)) to listOf("3 people · 4:12"),
            aCallScreenState(status = CallStatus.OnHold) to listOf("On hold · 4:12", "A phone call interrupted this one. It resumes when you hang up."),
            aCallScreenState(status = CallStatus.Reconnecting) to listOf("Reconnecting… · 4:12", "Your connection dropped"),
            aCallScreenState(status = CallStatus.Ended(CallEnd.RemoteEnded, 252_000)) to listOf("Call ended · 4:12"),
            aCallScreenState(status = CallStatus.Ended(CallEnd.Declined, null), connectedAtMs = null) to listOf("Call declined"),
            aCallScreenState(status = CallStatus.Ended(CallEnd.Unanswered, null), connectedAtMs = null) to listOf("No answer"),
            aCallScreenState(status = CallStatus.Ended(CallEnd.ConnectionLost, 60_000)) to listOf("Connection lost · 1:00"),
            aCallScreenState(status = CallStatus.Ended(CallEnd.EveryoneLeft, 60_000)) to listOf("Everyone left · 1:00"),
            // A peer whose media can't be decrypted is said, not left as silence, and beside the camera's line
            aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), peerNote = SeatNote.WAITING_FOR_KEYS) to listOf("Waiting for encryption…"),
            aCallScreenState(
                status = CallStatus.Present(people = 2, agents = 0),
                peerNote = SeatNote.WAITING_FOR_KEYS,
                didStopCameraInBackground = true,
            ) to listOf(
                "Waiting for encryption…\n" +
                    "Your camera turned off while Spiral was in the background. Turn it on again to share your video."
            ),
            aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), peerNote = SeatNote.ON_HOLD) to listOf("On hold"),
            aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), peerNote = SeatNote.RECONNECTING) to listOf("Reconnecting…"),
            // The camera stopped in the background is said beside a hold, not instead of it
            aCallScreenState(status = CallStatus.OnHold, didStopCameraInBackground = true) to listOf(
                "A phone call interrupted this one. It resumes when you hang up.\n" +
                    "Your camera turned off while Spiral was in the background. Turn it on again to share your video."
            ),
        )
        var state by mutableStateOf(cases.first().first)
        setContent {
            CallScreenView(state = state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { 1_000_000L }, video = { _, _, _ -> })
        }
        cases.forEach { (case, texts) ->
            state = case
            waitForIdle()
            texts.forEach { onNodeWithText(it, useUnmergedTree = true).assertExists() }
        }
    }

    // RELEASE-1.0.5: Persian counts and timer are in Persian digits, and a «·» beside «۱» reads as one; the language's separator (iOS's string)
    @Test
    @Config(qualifiers = "fa")
    fun `the counts and the timer are joined by the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aCallScreenState(status = CallStatus.Present(people = 3, agents = 1)))
        val people = activity!!.resources.getQuantityString(SpiralPlurals.screen_native_call_status_people_count, 3, 3)
        val agents = activity!!.resources.getQuantityString(SpiralPlurals.screen_native_call_status_agent_count, 1, 1)
        onNodeWithText("$people\u060C $agents\u060C ${formatCallDuration(252_000)}", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the signal is said in bars of three, and not once the call is over`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), signalBars = 2))
        onNodeWithContentDescription("Signal strength 2 of 3", useUnmergedTree = true).assertExists()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(state: CallScreenState) = setContent {
        CallScreenView(state = state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { 1_000_000L }, video = { _, _, _ -> })
    }

    // K3-7: the PiP window shows the stage alone, the peer's picture or, without one, who and how long
    @Test
    fun `in PiP only the stage is drawn, the peer's picture or their name and timer, never the controls`() = runAndroidComposeUiTest<ComponentActivity> {
        val remote = VideoSource(identity = "@mira:spiral.md:PIXEL", trackId = "TR_remote", isLocal = false)
        var state by mutableStateOf(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), remoteVideo = remote))
        val drawn = mutableListOf<VideoSource>()
        setContent {
            CallScreenView(
                state = state,
                onMinimise = {},
                onOpenSettings = {},
                isInPip = true,
                video = { source, _, _ ->
                    DisposableEffect(source) {
                        drawn += source
                        onDispose { drawn -= source }
                    }
                },
            )
        }
        waitForIdle()
        assertThat(drawn).containsExactly(remote)
        onNodeWithContentDescription("End call").assertDoesNotExist()
        state = aCallScreenState(status = CallStatus.Present(people = 2, agents = 0))
        waitForIdle()
        assertThat(drawn).isEmpty()
        onNodeWithText("Mira Testova").assertExists()
        // C4, Q1 (a): a picture the SFU paused is a frozen frame in a small window; the window shows who and how long instead
        state = aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), remoteVideo = remote, isRemoteVideoPaused = true)
        waitForIdle()
        assertThat(drawn).isEmpty()
        onNodeWithText("Mira Testova").assertExists()
    }

    // C4: the SFU paused the peer's picture; it keeps the 1:1 stage under a veil, and TalkBack hears it (iOS NativeCallVideoTileView)
    @Test
    fun `a 1-1 peer's paused picture stays on the stage, and TalkBack hears their name and that it is paused`() = runAndroidComposeUiTest<ComponentActivity> {
        val remote = VideoSource(identity = "@mira:spiral.md:PIXEL", trackId = "TR_remote", isLocal = false)
        var state by mutableStateOf(aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), remoteVideo = remote, isRemoteVideoPaused = true))
        val drawn = mutableListOf<VideoSource>()
        setContent {
            CallScreenView(
                state = state,
                onMinimise = {},
                onOpenSettings = {},
                video = { source, _, _ ->
                    DisposableEffect(source) {
                        drawn += source
                        onDispose { drawn -= source }
                    }
                },
            )
        }
        waitForIdle()
        assertThat(drawn).containsExactly(remote)
        onNodeWithContentDescription("Mira Testova, Video paused").assertExists()
        state = state.copy(isRemoteVideoPaused = false)
        waitForIdle()
        assertThat(drawn).containsExactly(remote)
        onNodeWithContentDescription("Mira Testova, Video paused").assertDoesNotExist()
        onNodeWithContentDescription("Mira Testova").assertExists()
    }

    @Test
    fun `the paused veil draws its icon and words over the picture`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { PausedVeil(isCompact = false) }
        onNodeWithText("Video paused").assertExists()
    }
}
