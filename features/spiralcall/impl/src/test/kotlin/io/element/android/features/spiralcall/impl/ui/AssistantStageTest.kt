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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantStageState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsEvent
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.features.spiralcall.impl.ui.assistants.SheetText
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The assistant's page drawn: nothing in it moves whatever comes or goes, and what a screen reader has of it. */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantStageTest : RobolectricTest() {
    private val events = mutableListOf<CallScreenEvent>()
    private var state by mutableStateOf(call(CallStatus.Ringing, AssistantStageState.unknown(hasButton = true)))

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `360 dp, English`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, Ukrainian`() = nothingMoves()

    @Test
    @Config(qualifiers = "ar-w411dp-h891dp")
    fun `411 dp, Arabic`() = nothingMoves()

    @Test
    @Config(qualifiers = "de-w360dp-h740dp")
    fun `360 dp, German`() = nothingMoves()

    // «Verbindung wird wiederhergestellt …» takes two lines
    @Test
    @Config(qualifiers = "de-w320dp-h640dp")
    fun `320 dp, German`() = nothingMoves()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp", fontScale = 2f)
    fun `360 dp, Ukrainian at 200 %`() = nothingMoves()

    @Test
    @Config(qualifiers = "de-w411dp-h891dp", fontScale = 2f)
    fun `411 dp, German at 200 %`() = nothingMoves()

    private fun nothingMoves() = page(elapsed = 3_852_000) {
        val before = placed()
        fun step(what: String, next: CallScreenState) {
            show(next)
            assertWithMessage(what).that(placed()).isEqualTo(before)
        }
        val rest = aStage()
        step("it answers", call(PRESENT, rest))
        step("it interprets", call(PRESENT, rest.copy(status = BOTH_WAYS, interpretsInto = UKRAINIAN, isInterpreterPending = true)))
        step("something wasn't delivered", call(PRESENT, rest.copy(status = BOTH_WAYS, isNotDelivered = true)))
        step("a limit stops it", call(PRESENT, rest.copy(status = LIMIT, isLimit = true)))
        step("it records", call(PRESENT, rest).copy(isRecording = true))
        step("our camera is on", call(PRESENT, rest).copy(localVideo = LOCAL))
        step("the link drops", call(CallStatus.Reconnecting, rest))
        step("it is held", call(CallStatus.OnHold, rest))
        step("it goes", call(PRESENT, rest.copy(status = null, isInCall = false)))
        step("the call ends", call(CallStatus.Ended(CallEnd.RemoteEnded, 60_000), AssistantStageState.unknown(hasButton = true)))
        // The assistant's button keeps its place when the camera's flip comes beside it
        val left = assistant().left
        show(call(PRESENT, rest).copy(localVideo = LOCAL, isCameraOn = true))
        assertThat(onNodeWithTag(LOCAL.trackId, useUnmergedTree = true).getBoundsInRoot().width.value).isWithin(0.5f).of(84f)
        onNodeWithContentDescription(open()).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val flip = onNodeWithContentDescription(activity!!.getString(SpiralStrings.a11y_native_call_switch_camera)).assertWidthIsAtLeast(48.dp)
        val end = onNodeWithContentDescription(activity!!.getString(SpiralStrings.a11y_native_call_end)).getBoundsInRoot()
        assertWithMessage("the flip and hang-up don't share a place").that(overlaps(flip.getBoundsInRoot(), end)).isFalse()
        assertWithMessage("hang-up is whole").that(end.width.value).isWithin(0.5f).of(64f)
        assertThat(left.value).isGreaterThan(0f)
    }

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun `the name is the heading with its role, the timer has no count of people, and a tap opens the sheet`() = page {
        show(call(PRESENT, aStage()))
        val heading = onNodeWithText("Olena").fetchSemanticsNode().config
        assertThat(heading.getOrNull(SemanticsProperties.Heading)).isNotNull()
        assertThat(heading[SemanticsProperties.Text].map { it.text }).containsExactly("Olena", "assistant").inOrder()
        onNodeWithText("0:00").assertExists()
        onNodeWithText("Listening").assertExists()
        onNodeWithContentDescription("Assistant").performClick()
        assertThat(events).containsExactly(CallScreenEvent.Assistants(AssistantsEvent.Open))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun `the interpreter's language on the picture is said as what it is, and over, nothing is left to tap`() = page {
        show(call(PRESENT, aStage().copy(status = BOTH_WAYS, interpretsInto = UKRAINIAN)))
        onNodeWithContentDescription("Translation, Ukrainian").assertExists()
        // The running timer is no news; what the assistant does is
        val timer = onNodeWithText("0:00").fetchSemanticsNode().config
        assertThat(timer.getOrNull(SemanticsProperties.LiveRegion)).isNull()
        val doing = onNodeWithText("Translating both ways").fetchSemanticsNode().config
        assertThat(doing.getOrNull(SemanticsProperties.LiveRegion)).isNotNull()

        show(call(CallStatus.Ended(CallEnd.RemoteEnded, 60_000), AssistantStageState.unknown(hasButton = true)))
        onNodeWithContentDescription("Assistant").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun `a person who joins makes it an ordinary call, with its pill, its whole name and both of them counted`() = page {
        show(call(PRESENT, aStage()))
        onNodeWithContentDescription("Assistant").assertExists()
        val pill = withAssistants(anAssistantsPillState())
        show(call(CallStatus.Present(people = 2, agents = 1), aStage()).copy(assistants = pill))
        onNodeWithContentDescription("Assistant").assertDoesNotExist()
        onNodeWithContentDescription("Your assistant").assertExists()
        onNodeWithText("Olena · assistant").assertExists()
        onNodeWithText("2 people · 1 agent · 0:00").assertExists()
        // And back, once they left
        show(call(PRESENT, aStage()))
        onNodeWithContentDescription("Your assistant").assertDoesNotExist()
        onNodeWithText("Listening").assertExists()
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp")
    fun `hang-up is whole in an ordinary call with the camera on, on the narrowest phone`() = page {
        show(aCallScreenState(CallStatus.Present(people = 2, agents = 0), isCameraOn = true, localVideo = LOCAL))
        assertThat(onNodeWithContentDescription("End call").getBoundsInRoot().width.value).isWithin(0.5f).of(64f)
        onNodeWithContentDescription("Mute").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    private fun page(elapsed: Long = 0, test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setContent {
            CallScreenView(state.copy(eventSink = events::add), onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { elapsed }) { source, _, modifier ->
                Box(modifier.testTag(source.trackId))
            }
        }
        mainClock.advanceTimeBy(1_000)
        test()
    }

    /** The ring moves for as long as the assistant is heard: the clock is the test's, as nothing comes to rest. */
    private fun AndroidComposeUiTest<ComponentActivity>.show(next: CallScreenState) {
        runOnUiThread { state = next }
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    /** The name, and the assistant's button. */
    private fun AndroidComposeUiTest<ComponentActivity>.placed(): List<DpRect> = listOf(onNodeWithText("Olena").getBoundsInRoot(), assistant())

    private fun AndroidComposeUiTest<ComponentActivity>.assistant() = onNodeWithContentDescription(open()).getBoundsInRoot()

    private fun AndroidComposeUiTest<ComponentActivity>.open() = activity!!.getString(SpiralStrings.screen_native_call_control_agent)

    private fun overlaps(one: DpRect, other: DpRect) = one.left < other.right && other.left < one.right && one.top < other.bottom && other.top < one.bottom

    private val DpRect.width get() = right - left

    private fun aStage() = AssistantStageState.unknown(hasButton = true)
        .copy(status = SheetText.of(SpiralStrings.screen_native_call_agent_pill_listening), isButtonEnabled = true, isInCall = true)

    private fun call(status: CallStatus, stage: AssistantStageState) = aCallScreenState(
        status = status,
        title = "Olena · assistant",
        connectedAtMs = 0L.takeIf { status != CallStatus.Ringing },
        signalBars = 3.takeIf { status is CallStatus.Present },
        assistants = AssistantsUiState.NONE.copy(stage = stage),
    )

    private companion object {
        val PRESENT = CallStatus.Present(people = 0, agents = 1)
        val LOCAL = VideoSource("@me:h:PHONE", "TR_local", isLocal = true)
        val BOTH_WAYS = SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways)

        // The longest of them
        val LIMIT = SheetText.of(
            SpiralStrings.screen_native_call_limit_assistant_paused_until,
            SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_agent_usage_until_wednesday)),
        )
    }
}
