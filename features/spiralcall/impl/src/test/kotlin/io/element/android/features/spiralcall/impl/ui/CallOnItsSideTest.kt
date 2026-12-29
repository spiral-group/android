/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone held on its side: how long the call goes and that it is over are seen without scrolling, and nothing moves as they change. */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallOnItsSideTest : RobolectricTest() {
    // The least there is: a 360 dp phone's side less the system's bars, and the smallest phone's
    @Test
    @Config(qualifiers = "uk-w640dp-h312dp-land")
    fun `a small phone's audio call shows its timer and its end`() = theLineIsSeen()

    @Test
    @Config(qualifiers = "en-w568dp-h320dp-land")
    fun `the smallest phone's audio call shows its timer and its end`() = theLineIsSeen()

    @Test
    @Config(qualifiers = "uk-w760dp-h360dp-land")
    fun `a phone's audio call shows its timer and its end`() = theLineIsSeen()

    @Test
    @Config(qualifiers = "uk-w760dp-h360dp-land", fontScale = 2f)
    fun `at 200 % too`() = theLineIsSeen()

    @Test
    @Config(qualifiers = "ar-w640dp-h360dp-land", fontScale = 2f)
    fun `right to left at 200 % too`() = theLineIsSeen()

    // A phone in split screen: as low, and too narrow for the face beside the words
    @Test
    @Config(qualifiers = "en-w320dp-h284dp")
    fun `in a low and narrow window the face gives way, the line whole with its lock, and nothing scrolls`() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        for (assistants in listOf(AssistantsUiState.NONE, withAssistants(anAssistantsPillState()))) {
            for (status in listOf(PRESENT, CallStatus.Reconnecting, ENDED)) {
                update { call(status).copy(assistants = assistants) }
                val what = "$status, ${assistants.pill != null}"
                onNodeWithTag(CALL_FACE).assertDoesNotExist()
                val name = onNodeWithText("Mira Testova")
                assertWithMessage("$what: the name is cut").that(name.getBoundsInRoot()).isEqualTo(name.getUnclippedBoundsInRoot())
                val line = onNodeWithText("4:12", substring = true, useUnmergedTree = true)
                assertWithMessage("$what: the line is cut").that(line.getBoundsInRoot()).isEqualTo(line.getUnclippedBoundsInRoot())
                val laidOut = mutableListOf<TextLayoutResult>()
                line.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laidOut)
                assertWithMessage("$what: the line wraps away from its lock").that(laidOut.single().lineCount).isEqualTo(1)
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h284dp")
    fun `without the face its name says in which language they are heard`() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        update { call().copy(heardIn = UKRAINIAN) }
        onNodeWithContentDescription("Mira Testova, You hear them in Ukrainian").assertExists()
    }

    @Test
    @Config(qualifiers = "en-w640dp-h312dp-land")
    fun `a phone on its side has the face`() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        update { call() }
        onNodeWithTag(CALL_FACE).assertExists()
    }

    /** With the assistants' pill and without, and under a name that takes several lines. */
    private fun theLineIsSeen() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        for (assistants in listOf(AssistantsUiState.NONE, withAssistants(anAssistantsPillState(others = 1)))) {
            for (name in listOf("Mira Testova", LONG_NAME)) {
                for (status in listOf(PRESENT, CallStatus.Reconnecting, CallStatus.OnHold, ENDED)) {
                    update { call(status).copy(title = name, assistants = assistants) }
                    val what = "$name, $status, ${assistants.pill != null}"
                    val line = onNodeWithText(formatCallDuration(MINUTES), substring = true, useUnmergedTree = true)
                    val whole = line.getUnclippedBoundsInRoot()
                    assertWithMessage("$what: the line is cut").that(line.getBoundsInRoot()).isEqualTo(whole)
                    assertWithMessage("$what: the line is over the controls").that(whole.bottom.value).isAtMost(end().getBoundsInRoot().top.value)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "uk-w640dp-h360dp-land")
    fun `the name and the controls stay where they are when the call is held, breaks off and ends`() = theNameStays()

    @Test
    @Config(qualifiers = "de-w760dp-h360dp-land")
    fun `they stay in German too`() = theNameStays()

    private fun theNameStays() = runAndroidComposeUiTest<ComponentActivity> {
        state = call()
        show()
        val before = placed()
        for (status in listOf(CallStatus.OnHold, CallStatus.Reconnecting, PRESENT, ENDED)) {
            update { call(status) }
            assertWithMessage("$status").that(placed()).isEqualTo(before)
        }
        update { call().copy(peerNote = SeatNote.WAITING_FOR_KEYS, heardIn = UKRAINIAN) }
        assertWithMessage("a wait for the keys, a language heard").that(placed()).isEqualTo(before)
    }

    @Test
    @Config(qualifiers = "uk-w640dp-h360dp-land")
    fun `what the translation tells and a ring stand in the head, over neither the name nor the timer`() = theHeadHoldsThem()

    @Test
    @Config(qualifiers = "en-w760dp-h360dp-land")
    fun `what the translation tells and a ring stand in the head, in English`() = theHeadHoldsThem()

    private fun theHeadHoldsThem() = runAndroidComposeUiTest<ComponentActivity> {
        state = call().copy(isRecording = true, translate = aTranslateButtonState(UKRAINIAN, hasNewLanguage = true))
        show()
        val before = placed()
        val name = onNodeWithText("Mira Testova").getBoundsInRoot()
        update { copy(capsule = AVAILABLE) }
        val listen = onNodeWithText(text(SpiralStrings.screen_native_call_capsule_listen)).getBoundsInRoot()
        assertThat(listen.bottom.value).isAtMost(name.top.value)
        assertThat(placed()).isEqualTo(before)
        update { copy(waitingRing = WaitingRing("ring", "Marta Illienko", null, isVideo = false)) }
        val caller = onNodeWithText("Marta Illienko", useUnmergedTree = true).getBoundsInRoot()
        assertThat(caller.bottom.value).isAtMost(name.top.value)
        val minimise = onNodeWithContentDescription(text(SpiralStrings.a11y_native_call_minimize)).getBoundsInRoot()
        assertThat(caller.left.value).isAtLeast(minimise.right.value)
        assertThat(placed()).isEqualTo(before)
    }

    @Test
    @Config(qualifiers = "en-w760dp-h360dp-land", fontScale = 2f)
    fun `over a video at 200 % what the translation tells is whole, above the controls`() = runAndroidComposeUiTest<ComponentActivity> {
        state = call().copy(remoteVideo = VideoSource("@mira:h:PIXEL", REMOTE, isLocal = false), capsule = AVAILABLE)
        show()
        val words = onNodeWithText("Translation into Ukrainian is available", useUnmergedTree = true)
        val laidOut = mutableListOf<TextLayoutResult>()
        words.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laidOut)
        assertWithMessage("cut").that(laidOut.single().hasVisualOverflow).isFalse()
        val whole = words.getUnclippedBoundsInRoot()
        assertThat(words.getBoundsInRoot()).isEqualTo(whole)
        assertThat(whole.bottom.value).isAtMost(end().getBoundsInRoot().top.value)
    }

    private var state by mutableStateOf(call())

    private fun call(status: CallStatus = PRESENT) = aCallScreenState(status, connectedAtMs = 0)

    private fun AndroidComposeUiTest<ComponentActivity>.show() {
        setContent {
            CallScreenView(state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { MINUTES }) { source, _, modifier ->
                Box(modifier.testTag(source.trackId))
            }
        }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.update(change: CallScreenState.() -> CallScreenState) {
        runOnUiThread { state = state.change() }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.placed(): List<DpRect> =
        listOf(onNodeWithText("Mira Testova").getBoundsInRoot(), end().getBoundsInRoot())

    private fun AndroidComposeUiTest<ComponentActivity>.end(): SemanticsNodeInteraction =
        onNodeWithContentDescription(text(SpiralStrings.a11y_native_call_end))

    private fun AndroidComposeUiTest<ComponentActivity>.text(id: Int) = activity!!.getString(id)

    private companion object {
        val PRESENT = CallStatus.Present(people = 2, agents = 1)
        val ENDED = CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 252_000)
        const val LONG_NAME = "Мирослава Володимирівна Довгопрізвищенко-Коваленко"
        const val REMOTE = "TR_remote"
        const val MINUTES = 252_000L
    }
}
