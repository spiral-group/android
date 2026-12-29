/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The call bar (W7 § 9): the name, the timer, how it ended, standing still; a tap goes back to the call. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallBarTest : RobolectricTest() {
    @Test
    fun `the timer runs from the first connect, and an ended call says how it ended without a timer`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(CallBarState("Mira", connectedAtMs = 0, end = null, isMuted = false, isMicrophoneBlocked = false, isRecording = false))
        var now = 61_000L
        setContent { CallBar(state = state, onClick = {}, elapsedRealtime = { now }) }
        onNodeWithText("1:01", useUnmergedTree = true).assertExists()
        state = state.copy(end = CallEnd.RemoteEnded)
        now = 999_000L
        onNodeWithText("Call ended", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the bar is one button, named for its call, that goes back to it`() = runAndroidComposeUiTest<ComponentActivity> {
        var taps = 0
        setContent {
            CallBar(
            CallBarState("Mira", connectedAtMs = 0, end = null, isMuted = true, isMicrophoneBlocked = false, isRecording = true),
            onClick = { taps++ },
            elapsedRealtime = { 0L }
        )
        }
        onNodeWithContentDescription("Ongoing call with Mira. Tap to return.").performClick()
        assertThat(taps).isEqualTo(1)
    }

    @Test
    fun `the host shows the bar only while a call is on, and its tap opens the call's screen`() = runAndroidComposeUiTest<ComponentActivity> {
        val registry = FakeCallRegistry()
        val context = ApplicationProvider.getApplicationContext<Application>()
        val host = DefaultCallBarHost(context, registry, FakeCallAudio(CallLog()))
        setContent { host.Render(Modifier) { Text("the chats") } }
        onNodeWithText("the chats").assertExists()
        onNodeWithContentDescription("Ongoing call with Mira. Tap to return.").assertDoesNotExist()
        registry.calls.value = mapOf(PRESENTER_CALL to aSnapshot())
        onNodeWithContentDescription("Ongoing call with Mira. Tap to return.").performClick()
        val opened = shadowOf(context).nextStartedActivity
        assertThat(opened.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        assertThat(opened.getStringExtra("md.spiral.EXTRA_CALL_ID")).isEqualTo("call-1")
        // The bar follows a call that may be over by now: its end isn't the screen's to say
        assertThat(opened.getBooleanExtra(SpiralCallActivity.EXTRA_FOLLOWS_CALL, false)).isTrue()
    }

    @Test
    fun `the bar draws the loudest voice of the call it leads back to`() = runAndroidComposeUiTest<ComponentActivity> {
        val registry = FakeCallRegistry()
        val host = DefaultCallBarHost(ApplicationProvider.getApplicationContext<Application>(), registry, FakeCallAudio(CallLog()))
        setContent { host.Render(Modifier) { Text("the chats") } }
        registry.calls.value = mapOf(PRESENTER_CALL to aSnapshot())
        mainClock.advanceTimeBy(500)
        waitForIdle()
        assertThat(registry.voicesRead).containsExactly(PRESENTER_CALL to null)
    }

    // C6: muted is a state one can talk into from the chat list without knowing; TalkBack hears it on the bar (iOS question 383)
    @Test
    fun `a muted live call's bar keeps its name and says Muted as its state`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallBar(state = barState(isMuted = true), onClick = {}, elapsedRealtime = { 0L }) }
        onNodeWithContentDescription(BAR_LABEL)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Muted"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun `an unmuted call's bar says no state`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallBar(state = barState(isMuted = false), onClick = {}, elapsedRealtime = { 0L }) }
        onNodeWithContentDescription(BAR_LABEL).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `once the call ended the bar says how, with no Muted and no mark`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallBar(state = barState(isMuted = true, end = CallEnd.RemoteEnded), onClick = {}, elapsedRealtime = { 0L }) }
        onNodeWithContentDescription(BAR_LABEL).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        onNodeWithText("Call ended", useUnmergedTree = true).assertExists()
    }

    // The bar is one TalkBack node, so its mark has none of its own: the rule it is drawn by is checked here, the picture in the previews
    @Test
    fun `the microphone's mark shows while muted or blocked in a live call, never once it ended`() {
        assertThat(barState(isMuted = true).isMicrophoneOffInLiveCall).isTrue()
        assertThat(barState(isMuted = false, isMicrophoneBlocked = true).isMicrophoneOffInLiveCall).isTrue()
        assertThat(barState(isMuted = false).isMicrophoneOffInLiveCall).isFalse()
        assertThat(barState(isMuted = true, end = CallEnd.RemoteEnded).isMicrophoneOffInLiveCall).isFalse()
        assertThat(barState(isMuted = false, isMicrophoneBlocked = true, end = CallEnd.RemoteEnded).isMicrophoneOffInLiveCall).isFalse()
    }

    @Test
    @Config(qualifiers = "uk")
    fun `in Ukrainian the bar says the microphone is off`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallBar(state = barState(isMuted = true), onClick = {}, elapsedRealtime = { 0L }) }
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Мікрофон вимкнено")).assertExists()
    }

    // Android records silence for us (W7 § 10.2): the person talks into nothing, as when muted, so the bar says so
    @Test
    fun `a blocked microphone is said on the bar instead of Muted, with the same mark`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallBar(state = barState(isMuted = false, isMicrophoneBlocked = true), onClick = {}, elapsedRealtime = { 0L }) }
        onNodeWithContentDescription(BAR_LABEL).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, BLOCKED))
    }

    @Test
    fun `the host says Muted from the call, and blocked from the audio only while the microphone is wanted`() = runAndroidComposeUiTest<ComponentActivity> {
        val registry = FakeCallRegistry()
        val audio = FakeCallAudio(CallLog())
        val context = ApplicationProvider.getApplicationContext<Application>()
        val host = DefaultCallBarHost(context, registry, audio)
        setContent { host.Render(Modifier) { Text("the chats") } }
        registry.calls.value = mapOf(PRESENTER_CALL to aSnapshot())
        waitForIdle()
        onNodeWithContentDescription(BAR_LABEL).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        audio.isMicrophoneSilenced.value = true
        waitForIdle()
        onNodeWithContentDescription(BAR_LABEL).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, BLOCKED))
        registry.calls.value = mapOf(PRESENTER_CALL to aSnapshot(isMicrophoneWanted = false))
        waitForIdle()
        onNodeWithContentDescription(BAR_LABEL).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Muted"))
    }

    // The host's rule: silenced while the person muted is muted, not blocked; silenced while wanted is blocked
    @Test
    fun `a silenced microphone is blocked only while the person wants it on`() {
        assertThat(aSnapshot(isMicrophoneWanted = true).barState(isMicrophoneSilenced = true).isMicrophoneBlocked).isTrue()
        assertThat(aSnapshot(isMicrophoneWanted = false).barState(isMicrophoneSilenced = true).isMicrophoneBlocked).isFalse()
        assertThat(aSnapshot(isMicrophoneWanted = true).barState(isMicrophoneSilenced = false).isMicrophoneBlocked).isFalse()
        assertThat(aSnapshot(isMicrophoneWanted = false).barState(isMicrophoneSilenced = true).isMuted).isTrue()
    }

    @Test
    fun `the bar steps aside while the call screen shows as the floating window`() {
        val call = aSnapshot()
        val calls = mapOf(call.id to call)
        assertThat(barCall(calls, Slots(), isCallScreenInWindow = false)).isEqualTo(call)
        assertThat(barCall(calls, Slots(), isCallScreenInWindow = true)).isNull()
        assertThat(barCall(emptyMap(), Slots(), isCallScreenInWindow = false)).isNull()
    }

    private fun barState(isMuted: Boolean, isMicrophoneBlocked: Boolean = false, end: CallEnd? = null) =
        CallBarState("Mira", connectedAtMs = 0, end = end, isMuted = isMuted, isMicrophoneBlocked = isMicrophoneBlocked, isRecording = false)

    private fun aSnapshot(isMicrophoneWanted: Boolean = true) = CallSnapshot(
        id = "call-1",
        sessionId = SessionId("@me:spiral.test"),
        roomId = RoomId("!dm:spiral.test"),
        title = "Mira",
        avatarUrl = null,
        media = CallMedia.AUDIO,
        scope = CallScope.DIRECT,
        isRoomEncrypted = true,
        state = CallSessionState.INITIAL.copy(state = CallState.CONNECTED, connectedAtMs = 0, isMicrophoneWanted = isMicrophoneWanted),
    )

    private companion object {
        const val BAR_LABEL = "Ongoing call with Mira. Tap to return."
        const val BLOCKED = "Blocked: another app or a quick setting has the microphone"
    }
}
