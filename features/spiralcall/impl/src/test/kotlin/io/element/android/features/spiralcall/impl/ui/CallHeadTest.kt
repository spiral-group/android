/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.DpRect
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantButtonState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantStageState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.features.spiralcall.impl.ui.assistants.SheetText
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What comes and goes in a call moves nothing: a recording, the translate button, an assistant in the status, an hour on the timer, the pill
 * over the controls and what it says. The status is what grows, so it is measured in the two languages the board was drawn in.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallHeadTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `360 dp, English`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun `411 dp, English`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "en-w480dp-h960dp")
    fun `480 dp, English`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w480dp-h960dp")
    fun `480 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, the pill`() = thePillMovesNothing()

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, the pill takes the place of the button over the controls, and nothing moves`() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        for (isVideo in listOf(true, false)) {
            update { video(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN), isVideo) }
            val before = placed(isVideo)
            assertThat(assistant().bottom.value).isAtMost(controls().first().top.value)
            update { copy(assistants = withAssistants()) }
            assertWithMessage("video $isVideo: known").that(placed(isVideo)).isEqualTo(before)
            update { copy(assistants = withAssistants(anAssistantsPillState())) }
            assertWithMessage("video $isVideo: in the call").that(placed(isVideo)).isEqualTo(before)
            onNodeWithContentDescription(text(SpiralStrings.screen_native_call_agent_center_open)).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp", fontScale = 2f)
    fun `360 dp at 200 %, the pill`() = thePillMovesNothing()

    // The narrowest screen whose row holds the name
    @Test
    @Config(qualifiers = "uk-w520dp-h960dp")
    fun `520 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w760dp-h360dp-land")
    fun `760 dp, on its side, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w568dp-h320dp-land")
    fun `568 dp, on its side, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `the pill has its row while an assistant is in the call, the controls stay, a small window has none`() = runAndroidComposeUiTest<ComponentActivity> {
        state = video(withAssistants())
        show()
        val whole = picture()
        val controls = controls()
        update { copy(assistants = withAssistants(anAssistantsPillState())) }
        assertThat(whole.bottom.value - picture().bottom.value).isWithin(0.5f).of(72f)
        assertThat(controls()).isEqualTo(controls)
        update { copy(assistants = withAssistants()) }
        assertThat(picture()).isEqualTo(whole)
        assertThat(controls()).isEqualTo(controls)

        update { copy(assistants = withAssistants(anAssistantsPillState())) }
        runOnUiThread { isInPip = true }
        waitForIdle()
        onNodeWithContentDescription(text(SpiralStrings.screen_native_call_agent_pill_your_assistant)).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "uk-w640dp-h360dp-land")
    fun `on a small phone's side the pill stands before the controls and takes no height from the picture`() = runAndroidComposeUiTest<ComponentActivity> {
        state = video(withAssistants())
        show()
        val whole = picture()
        update { copy(assistants = withAssistants(anAssistantsPillState(others = 1))) }
        assertThat(picture()).isEqualTo(whole)
        assertThat(pill().right).isLessThan(controls().first().left)
    }

    @Test
    @Config(qualifiers = "uk-w568dp-h320dp-land")
    fun `the smallest phone on its side leaves the pill its room before the controls`() = runAndroidComposeUiTest<ComponentActivity> {
        state = video(withAssistants(anAssistantsPillState(others = 1).copy(line = LONG))).copy(isCameraOn = true)
        show()
        val pill = pill()
        assertThat((pill.right - pill.left).value).isAtLeast(99f)
        assertThat(pill.left.value).isAtLeast(0f)
        assertThat(pill.right.value).isAtMost(assistant().left.value)
        assertThat(controls().last().right.value).isAtMost(568f)
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `the pill of an assistant that left is neither tapped nor read out while its row closes`() = runAndroidComposeUiTest<ComponentActivity> {
        state = video(withAssistants(anAssistantsPillState()))
        show()
        val whole = picture()
        mainClock.autoAdvance = false
        update { copy(assistants = withAssistants()) }
        mainClock.advanceTimeBy(100)
        waitForIdle()
        assertThat(picture()).isNotEqualTo(whole)
        onNodeWithContentDescription(text(SpiralStrings.screen_native_call_agent_pill_your_assistant)).assertDoesNotExist()
        mainClock.autoAdvance = true
    }

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, a video with all over it`() = nothingOverlaps()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp", fontScale = 2f)
    fun `360 dp at 200 %, a video with all over it`() = nothingOverlaps()

    @Test
    @Config(qualifiers = "uk-w640dp-h360dp-land")
    fun `640 dp, on its side, a video with all over it`() = nothingOverlaps()

    @Test
    @Config(qualifiers = "uk-w760dp-h360dp-land", fontScale = 2f)
    fun `760 dp, on its side at 200 %, a video with all over it`() = nothingOverlaps()

    /** REC, a language, a second assistant, a held call and our own picture: the pill has its own place, a finger's height. */
    private fun nothingOverlaps() = runAndroidComposeUiTest<ComponentActivity> {
        state = video(withAssistants(anAssistantsPillState(others = 1))).copy(
            isRecording = true,
            isCameraOn = true,
            localVideo = VideoSource("@me:h:PHONE", LOCAL, isLocal = true),
            translate = aTranslateButtonState(UKRAINIAN),
            heardIn = UKRAINIAN,
            heldCall = HeldCall("Marta Illienko"),
        )
        show()
        val pill = pill()
        assertThat((pill.bottom - pill.top).value).isAtLeast(47.5f)
        assertThat((pill.right - pill.left).value).isAtLeast(48f)
        assertThat(pill.top.value).isAtLeast(picture().bottom.value)
        for (control in controls()) {
            assertThat((control.bottom - control.top).value).isAtLeast(47.5f)
            assertThat((control.right - control.left).value).isAtLeast(47.5f)
            assertWithMessage("the pill over a control").that(overlap(pill, control)).isFalse()
        }
    }

    // A person joins the call with my assistant: the page goes, and what is under a finger stays under it
    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, a person joins`() = nothingMovesUnderAFinger()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp, a person joins`() = nothingMovesUnderAFinger()

    @Test
    @Config(qualifiers = "ar-w360dp-h740dp", fontScale = 2f)
    fun `360 dp, right to left at 200 %, a person joins`() = nothingMovesUnderAFinger()

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, a person joins`() = nothingMovesUnderAFinger()

    @Test
    @Config(qualifiers = "uk-w760dp-h360dp-land")
    fun `760 dp, on its side, a person joins`() = nothingMovesUnderAFinger()

    private fun nothingMovesUnderAFinger() = runAndroidComposeUiTest<ComponentActivity> {
        val page = aCallScreenState(
            status = CallStatus.Present(people = 0, agents = 1),
            assistants = AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = true)),
        )
        state = page
        show()
        for (isCameraOn in listOf(false, true)) {
            update { page.copy(isCameraOn = isCameraOn) }
            val before = controls()
            update {
                copy(
                    status = CallStatus.Present(people = 2, agents = 1),
                    assistants = withAssistants(anAssistantsPillState()),
                )
            }
            assertWithMessage("camera $isCameraOn").that(controls()).isEqualTo(before)
            for (control in controls()) assertThat(overlap(pill(), control)).isFalse()
        }
    }

    private var state by mutableStateOf(aCallScreenState(CallStatus.OnHold))
    private var isInPip by mutableStateOf(false)
    private var elapsed by mutableLongStateOf(0L)

    private fun AndroidComposeUiTest<ComponentActivity>.show() {
        setContent {
            CallScreenView(state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { elapsed }, isInPip = isInPip) { source, _, modifier ->
                Box(modifier.testTag(source.trackId))
            }
        }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.update(change: CallScreenState.() -> CallScreenState) {
        runOnUiThread { state = state.change() }
        waitForIdle()
    }

    private fun video(assistants: AssistantsUiState, isVideo: Boolean = true) = aCallScreenState(
        status = CallStatus.Present(people = 2, agents = 0),
        connectedAtMs = 0,
        remoteVideo = VideoSource("@mira:h:PIXEL", REMOTE, isLocal = false).takeIf { isVideo },
        assistants = assistants,
    )

    private fun nothingMoves() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        for (isVideo in listOf(true, false)) stays("video $isVideo", isVideo)
    }

    /** Where the status under the name wraps by itself, only the pill comes, says more, and goes. */
    private fun thePillMovesNothing() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        for (isVideo in listOf(true, false)) {
            val rest = anAssistantsPillState()
            update { video(withAssistants(rest), isVideo) }
            val before = placed(isVideo)
            for (pill in listOf(rest, rest.copy(others = 1), rest.copy(others = 1, line = LONG), rest)) {
                update { copy(assistants = withAssistants(pill)) }
                assertWithMessage("video $isVideo: $pill").that(placed(isVideo)).isEqualTo(before)
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.stays(call: String, isVideo: Boolean) {
        elapsed = MINUTES
        // «Assistant» first in the row, from the first frame
        update { video(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN), isVideo) }
        val row = controls()
        val button = assistant()
        assertWithMessage("$call: beside the microphone").that(button.top).isEqualTo(row.first().top)
        assertWithMessage("$call: before the microphone").that(button.right.value).isAtMost(row.first().left.value)
        update { copy(assistants = withAssistants()) }
        assertWithMessage("$call: the assistants are known").that(controls() + assistant()).isEqualTo(row + button)
        update { copy(assistants = withAssistants(anAssistantsPillState())) }
        assertWithMessage("$call: one is in the call").that(controls() + assistant()).isEqualTo(row + button)
        val before = placed(isVideo)
        fun step(what: String, change: CallScreenState.() -> CallScreenState) {
            update(change)
            assertWithMessage("$call: $what").that(placed(isVideo)).isEqualTo(before)
        }
        step("another one comes") { copy(assistants = withAssistants(anAssistantsPillState(others = 1))) }
        step("an assistant is in the call") { copy(status = CallStatus.Present(people = 2, agents = 2)) }
        val pill = pill()
        step("a recording starts") { copy(isRecording = true) }
        step("the translate button comes") { copy(translate = aTranslateButtonState()) }
        step("the call is heard in a language") { copy(translate = aTranslateButtonState(UKRAINIAN)) }
        assertWithMessage("$call: the pill").that(pill()).isEqualTo(pill)
        step("the pill has more to say") { copy(assistants = withAssistants(anAssistantsPillState(others = 1).copy(line = LONG))) }
        step("the pill has less to say") { copy(assistants = withAssistants(anAssistantsPillState(others = 1))) }
        elapsed = HOUR
        step("an hour") { this }
        step("all of it goes") { copy(isRecording = false, translate = null) }
        assertWithMessage("$call: the pill").that(pill()).isEqualTo(pill)
        val over = AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN, isPillPlaceKept = true)
        step("the call ends") { copy(status = CallStatus.Ended(CallEnd.RemoteEnded, HOUR), assistants = over) }
        assertWithMessage("$call: the call ends").that(assistant()).isEqualTo(button)
    }

    /** The name and the controls, and the picture in a video call. The timer's own width is its line's. */
    private fun AndroidComposeUiTest<ComponentActivity>.placed(isVideo: Boolean): List<DpRect> =
        listOf(onNodeWithText("Mira Testova").getBoundsInRoot()) + controls() + listOfNotNull(if (isVideo) picture() else null)

    private fun AndroidComposeUiTest<ComponentActivity>.picture(): DpRect = onNodeWithTag(REMOTE, useUnmergedTree = true).getBoundsInRoot()

    private fun AndroidComposeUiTest<ComponentActivity>.controls(): List<DpRect> = listOf(
        SpiralStrings.screen_native_call_control_mute,
        SpiralStrings.screen_native_call_control_video,
        SpiralStrings.screen_native_call_control_sound,
        SpiralStrings.a11y_native_call_end,
    ).map { onNodeWithContentDescription(text(it)).getBoundsInRoot() }

    private fun AndroidComposeUiTest<ComponentActivity>.assistant(): DpRect =
        onNodeWithContentDescription(text(SpiralStrings.screen_native_call_agent_center_open)).getBoundsInRoot()

    private fun AndroidComposeUiTest<ComponentActivity>.pill(): DpRect =
        onNodeWithContentDescription(text(SpiralStrings.screen_native_call_agent_pill_your_assistant)).getBoundsInRoot()

    private fun AndroidComposeUiTest<ComponentActivity>.text(id: Int) = activity!!.getString(id)

    private fun overlap(one: DpRect, other: DpRect) = one.left < other.right && other.left < one.right && one.top < other.bottom && other.top < one.bottom

    private companion object {
        val LONG = SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways)
        const val LOCAL = "TR_local"
        const val REMOTE = "TR_remote"
        const val MINUTES = 252_000L
        const val HOUR = 3_852_000L
    }
}
