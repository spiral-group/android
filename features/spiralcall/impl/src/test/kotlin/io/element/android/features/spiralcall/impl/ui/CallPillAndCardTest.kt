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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantButtonState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.features.spiralcall.impl.ui.assistants.SheetText
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent.Stopped.Reason
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What stands over the controls, the assistants' pill and an event's card, is as wide as the controls with hang-up, from edge to edge, whatever
 * it says and in the same frame; a phone on its side keeps the pill as wide as its words. Neither moves the controls.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallPillAndCardTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, the pill is as wide as the controls`() = thePillIsTheControls(audio = 312f, video = 368f)

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp, the pill is as wide as the controls`() = thePillIsTheControls(audio = 276f, video = 324f)

    // «Assistant» isn't among the controls there
    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, the pill is as wide as the controls`() = thePillIsTheControls(audio = 228f, video = 276f)

    @Test
    @Config(qualifiers = "ar-w411dp-h891dp")
    fun `right to left, the pill is as wide as the controls`() = thePillIsTheControls(audio = 312f, video = 368f)

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp", fontScale = 2f)
    fun `at 200 %, the pill is as wide as the controls`() = thePillIsTheControls(audio = 312f, video = 368f)

    private fun thePillIsTheControls(audio: Float, video: Float) = screen(call(withAssistants())) {
        for ((isVideo, width) in listOf(false to audio, true to video)) {
            update { call(withAssistants(), isVideo) }
            val controls = controls()
            for (pill in PILLS) {
                update { copy(assistants = withAssistants(pill)) }
                val what = "video $isVideo, ${pill.line}, ${pill.chip}"
                val shown = pill().getBoundsInRoot()
                val block = block()
                assertWithMessage("$what: the start").that(shown.left.value).isWithin(HALF).of(block.left.value)
                assertWithMessage("$what: the end").that(shown.right.value).isWithin(HALF).of(block.right.value)
                assertWithMessage("$what: the width").that((shown.right - shown.left).value).isWithin(HALF).of(width)
                assertWithMessage("$what: the foot").that((block.top - shown.bottom).value).isWithin(HALF).of(12f)
                assertWithMessage("$what: the controls").that(controls()).isEqualTo(controls)
            }
        }
    }

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `in the pill the face, the words and what it works with keep their places`() = screen(call(withAssistants(TRANSLATING))) {
        for (pill in listOf(TRANSLATING, MANY)) {
            update { copy(assistants = withAssistants(pill)) }
            val shown = pill().getBoundsInRoot()
            assertThat((shown.bottom - shown.top).value).isWithin(HALF).of(48f)
            val words = onNodeWithText("Перекладає", useUnmergedTree = true).getBoundsInRoot()
            assertWithMessage("8 + 32 + 12").that((words.left - shown.left).value).isWithin(HALF).of(52f)
            val codes = onNodeWithText(if (pill == MANY) "UA · EN · +2" else "UA", useUnmergedTree = true).getBoundsInRoot()
            assertWithMessage("${pill.chip}").that((shown.right - codes.right).value).isWithin(HALF).of(16f)
        }
    }

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `where the languages don't fit, the first and how many more stand there, and all of them are read out`() = screen(call(withAssistants(MANY))) {
        onNodeWithText("UA · +3", useUnmergedTree = true).assertIsDisplayed()
        assertThat(laidOut("Перекладає").isCut()).isFalse()
        val role = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        onAllNodes(role and hasContentDescription("Ваш асистент", substring = true)).assertCountEquals(1)
        for (language in listOf("українська", "англійська", "польська", "німецька")) {
            onNodeWithContentDescription(language, substring = true).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp", fontScale = 2f)
    fun `at 200 % long words take two lines, whole, and the pill grows up from its foot`() = screen(call(withAssistants(TRANSLATING))) {
        val controls = controls()
        val one = pill().getBoundsInRoot()
        update { copy(assistants = withAssistants(JOINS)) }
        val two = pill().getBoundsInRoot()
        assertThat(two.bottom).isEqualTo(one.bottom)
        assertThat(two.top).isLessThan(one.top)
        assertThat(controls()).isEqualTo(controls)
        val text = laidOut(text(SpiralStrings.screen_native_call_assistants_joins_when_answered))
        assertThat(text.lineCount).isEqualTo(2)
        assertThat(text.isCut()).isFalse()
    }

    /** The flip comes and goes in one frame, and the pill with it: as it stands, while its row opens, under an event that comes and goes. */
    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `the camera widens the pill and the card in the controls' own frame`() = screen(call(withAssistants())) {
        mainClock.autoAdvance = false
        var isCameraOn = false
        fun frames(what: String, count: Int, one: () -> SemanticsNodeInteraction) {
            repeat(count) { frame ->
                if (frame % 3 == 1) {
                    isCameraOn = !isCameraOn
                    runOnUiThread { state = state.copy(isCameraOn = isCameraOn) }
                    waitForIdle()
                }
                mainClock.advanceTimeByFrame()
                waitForIdle()
                val shown = one().getUnclippedBoundsInRoot()
                val block = block()
                assertWithMessage("$what, frame $frame").that((block.right - block.left).value).isWithin(1.1f).of(if (isCameraOn) 368f else 312f)
                // A row that opens stands in the middle by whole pixels
                assertWithMessage("$what, frame $frame: the start").that(shown.left.value).isWithin(1.1f).of(block.left.value)
                assertWithMessage("$what, frame $frame: the end").that(shown.right.value).isWithin(1.1f).of(block.right.value)
            }
        }
        runOnUiThread { state = state.copy(assistants = withAssistants(TRANSLATING)) }
        waitForIdle()
        repeat(2) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        frames("the pill comes", 24) { pill() }
        runOnUiThread { state = state.copy(assistants = withAssistants(MANY)) }
        frames("it says more", 24) { pill() }
        runOnUiThread { state = state.copy(capsule = event(AVAILABLE_EVENT, CapsuleAction.Listen)) }
        waitForIdle()
        mainClock.advanceTimeBy(1_500)
        waitForIdle()
        frames("an event stands there", 6) { card() }
        mainClock.autoAdvance = true
    }

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, an event's card is as wide as the controls, up from the pill's foot`() = theCardIsTheControls()

    @Test
    @Config(qualifiers = "de-w360dp-h740dp")
    fun `360 dp, an event's card is as wide as the controls, up from the pill's foot`() = theCardIsTheControls()

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp")
    fun `320 dp, an event's card is as wide as the controls, up from the pill's foot`() = theCardIsTheControls()

    @Test
    @Config(qualifiers = "ar-w411dp-h891dp", fontScale = 2f)
    fun `right to left at 200 %, an event's card is as wide as the controls, up from the pill's foot`() = theCardIsTheControls()

    private fun theCardIsTheControls() = screen(call(withAssistants())) {
        for (pill in listOf(null, TRANSLATING)) {
            for (isVideo in listOf(false, true)) {
                update { call(withAssistants(pill), isVideo) }
                val controls = controls()
                for (action in listOf(CapsuleAction.Listen, null)) {
                    update { copy(capsule = event(AVAILABLE_EVENT, action)) }
                    val what = "pill ${pill != null}, video $isVideo, $action"
                    val card = card().getBoundsInRoot()
                    val block = block()
                    assertWithMessage("$what: the start").that(card.left.value).isWithin(HALF).of(block.left.value)
                    assertWithMessage("$what: the end").that(card.right.value).isWithin(HALF).of(block.right.value)
                    assertWithMessage("$what: the foot").that((block.top - card.bottom).value).isWithin(HALF).of(12f)
                    assertWithMessage("$what: the controls").that(controls()).isEqualTo(controls)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun `411 dp, every event is said whole`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, every event is said whole in Ukrainian`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "ru-w411dp-h891dp")
    fun `411 dp, every event is said whole in Russian`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "de-w411dp-h891dp")
    fun `411 dp, every event is said whole in German`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp, every event is said whole in Ukrainian`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "de-w320dp-h640dp")
    fun `320 dp, every event is said whole in German`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "ru-w411dp-h891dp", fontScale = 1.3f)
    fun `at 130 % every event is said whole in Russian`() = everyEventIsWhole()

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp", fontScale = 2f)
    fun `at 200 % every event is said whole in Ukrainian`() = everyEventIsWhole(isWordKept = false)

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp", fontScale = 2f)
    fun `320 dp at 200 % every event is said whole in Ukrainian, its button too`() = everyEventIsWhole(isWordKept = false)

    @Test
    @Config(qualifiers = "nl-w360dp-h740dp", fontScale = 2f)
    fun `360 dp at 200 % every event is said whole in Dutch, its button too`() = everyEventIsWhole(isWordKept = false)

    /** The picture is composed while the card is measured, which nothing may ask for a width of its own. */
    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `an assistant with a picture has the same card as one with a letter`() = screen(call(withAssistants())) {
        val withLetter = event(AVAILABLE_EVENT, CapsuleAction.Listen)
        update { copy(capsule = withLetter) }
        val card = card().getBoundsInRoot()
        update { copy(capsule = withLetter.copy(agent = withLetter.agent!!.copy(avatarUrl = "mxc://spiral.md/bohdan"))) }
        assertThat(card().getBoundsInRoot()).isEqualTo(card)
    }

    /** Nothing cut, and no word broken in two: the button goes under the words before that. At 200 % the longest words break at any width. */
    private fun everyEventIsWhole(isWordKept: Boolean = true) = screen(call(withAssistants(TRANSLATING))) {
        for (isVideo in listOf(false, true)) {
            for ((event, action) in EVENTS) {
                for (language in listOf(UKRAINIAN, AZERBAIJANI)) {
                    update { call(withAssistants(TRANSLATING), isVideo).copy(capsule = event(event, action, language)) }
                    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and inTheCard(), useUnmergedTree = true)
                    assertThat(texts.fetchSemanticsNodes().size).isAtLeast(2)
                    for (node in texts.fetchSemanticsNodes()) {
                        val laidOut = mutableListOf<TextLayoutResult>()
                        node.config[SemanticsActions.GetTextLayoutResult].action!!(laidOut)
                        val text = laidOut.single()
                        val words = text.layoutInput.text.text
                        val what = "video $isVideo, «$words», $action"
                        assertWithMessage("$what is cut").that(text.isCut()).isFalse()
                        if (isWordKept) {
                            for (line in 0 until text.lineCount - 1) {
                                val end = text.getLineEnd(line)
                                assertWithMessage("$what: a word is broken at $end").that(words[end - 1].isLetter() && words[end].isLetter()).isFalse()
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "uk-w760dp-h360dp-land")
    fun `on a phone's side the pill is as wide as its words, before the controls`() = screen(call(withAssistants(TRANSLATING))) {
        val controls = controls()
        val short = pill().getBoundsInRoot()
        assertThat(short.right.value).isWithin(HALF).of(block().left.value - 12f)
        update { copy(assistants = withAssistants(anAssistantsPillState(others = 1))) }
        val long = pill().getBoundsInRoot()
        assertThat((long.right - long.left).value).isNotWithin(1f).of((short.right - short.left).value)
        assertThat(long.right).isEqualTo(short.right)
        assertThat(controls()).isEqualTo(controls)
    }

    // On my assistant's page, and once the call is over, nothing of a pill or a card is there
    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `the end takes the pill and keeps the controls`() = screen(call(withAssistants(TRANSLATING))) {
        val controls = controls()
        val over = AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN, isPillPlaceKept = true)
        update { copy(status = CallStatus.Ended(CallEnd.RemoteEnded, 252_000), assistants = over) }
        onAllNodesWithContentDescription("Ваш асистент", substring = true).assertCountEquals(0)
        assertThat(controls()).isEqualTo(controls)
    }

    private var state by mutableStateOf(call(AssistantsUiState.NONE))

    private fun call(assistants: AssistantsUiState, isVideo: Boolean = false) = aCallScreenState(
        status = CallStatus.Present(people = 2, agents = 1),
        isCameraOn = isVideo,
        remoteVideo = VideoSource("@mira:h:PIXEL", "TR_remote", isLocal = false).takeIf { isVideo },
        localVideo = VideoSource("@me:h:PHONE", "TR_local", isLocal = true).takeIf { isVideo },
        assistants = assistants,
    )

    /** One that opens the assistants, so that the whole card is one button and has bounds. */
    private fun event(event: SpiralCapsuleEvent, action: CapsuleAction?, language: LanguageLabel = UKRAINIAN) = aCapsuleState(
        event = event,
        action = action,
        owner = "Мирослава-Олександра",
        speakers = (event as? SpiralCapsuleEvent.OwnTranslating)?.let { listOf("Mira", "Taras", "Oksana") }.orEmpty(),
        language = language,
        canOpen = true,
    )

    private fun screen(first: CallScreenState, test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        state = first
        setContent {
            CallScreenView(state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { 252_000L }) { source, _, modifier ->
                Box(modifier.testTag(source.trackId))
            }
        }
        waitForIdle()
        test()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.update(change: CallScreenState.() -> CallScreenState) {
        runOnUiThread { state = state.change() }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(id: Int) = activity!!.getString(id)

    private fun AndroidComposeUiTest<ComponentActivity>.pill(): SemanticsNodeInteraction =
        onNodeWithContentDescription(text(SpiralStrings.screen_native_call_agent_pill_your_assistant), substring = true)

    private fun AndroidComposeUiTest<ComponentActivity>.card(): SemanticsNodeInteraction = onNode(isTheCard(), useUnmergedTree = true)

    private fun inTheCard() = hasAnyAncestor(isTheCard())

    /** The one button that holds the owner's name, its first half. */
    private fun isTheCard() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and
        hasAnyDescendant(hasText("Мирослава", substring = true))

    private fun AndroidComposeUiTest<ComponentActivity>.controls(): List<DpRect> = listOf(
        SpiralStrings.screen_native_call_control_mute,
        SpiralStrings.screen_native_call_control_video,
        SpiralStrings.screen_native_call_control_sound,
        SpiralStrings.a11y_native_call_end,
    ).map { onNodeWithContentDescription(text(it)).getBoundsInRoot() }

    /** The controls' capsule and hang-up beside it: from the first control, less what the capsule has round it, to hang-up's edge. */
    private fun AndroidComposeUiTest<ComponentActivity>.block(): DpRect {
        val end = onNodeWithContentDescription(text(SpiralStrings.a11y_native_call_end)).getBoundsInRoot()
        val width = activity!!.resources.configuration.screenWidthDp
        val isAssistantThere = width >= 356
        val first = onNodeWithContentDescription(
            text(if (isAssistantThere) SpiralStrings.screen_native_call_agent_center_open else SpiralStrings.screen_native_call_control_mute)
        ).getBoundsInRoot()
        val round = if (width < 400) 4.dp else 8.dp
        return if (first.left < end.left) {
            DpRect(first.left - round, end.top, end.right, end.bottom)
        } else {
            DpRect(end.left, end.top, first.right + round, end.bottom)
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.laidOut(words: String): TextLayoutResult {
        val laidOut = mutableListOf<TextLayoutResult>()
        onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laidOut)
        return laidOut.single()
    }

    /** `hasVisualOverflow` says so of half a pixel of a line's height too. */
    private fun TextLayoutResult.isCut() = isLineEllipsized(lineCount - 1) || getLineEnd(lineCount - 1) < layoutInput.text.length

    private companion object {
        /** A pixel's rounding, in dp. */
        const val HALF = 0.6f
        val AZERBAIJANI = LanguageLabel("az", "AZ", "Azerbaijani")
        val AVAILABLE_EVENT = SpiralCapsuleEvent.Available("uk", "@assistant-bohdan:spiral.md", "@bohdan:spiral.md")

        private fun aPill(
            line: Int,
            chip: AgentPill.Chip? = null,
            slot: AgentPill.Slot = AgentPill.Slot.Avatar,
            spoken: SheetText = YOURS,
        ): AssistantsPillState = anAssistantsPillState(line = SheetText.of(line), slot = slot, chip = chip, spoken = spoken)

        val YOURS = SheetText.of(SpiralStrings.screen_native_call_agent_pill_your_assistant)
        val TRANSLATING = aPill(SpiralStrings.screen_native_call_agent_pill_translating, AgentPill.Chip.Translation(listOf("UA"), more = 0))
        val MANY = aPill(
            SpiralStrings.screen_native_call_agent_pill_translating,
            AgentPill.Chip.Translation(listOf("UA", "EN"), more = 2),
            spoken = SheetText.of(
                SpiralStrings.a11y_native_call_agent_block_airing,
                SheetText.Arg.Text(YOURS),
                SheetText.Arg.Languages(
                    persistentListOf(UKRAINIAN, LanguageLabel("en", "EN", "English"), LanguageLabel("pl", "PL", "Polish"), LanguageLabel("de", "DE", "German"))
                ),
            ),
        )
        val JOINS = aPill(SpiralStrings.screen_native_call_assistants_joins_when_answered, slot = AgentPill.Slot.DimmedAvatar)
        val PILLS = listOf(
            anAssistantsPillState(),
            TRANSLATING,
            MANY,
            JOINS,
            aPill(SpiralStrings.screen_native_call_agent_pill_recording_not_saved, slot = AgentPill.Slot.Failure),
            aPill(SpiralStrings.screen_native_call_agent_pill_translation_paused, slot = AgentPill.Slot.Paused),
            aPill(SpiralStrings.screen_native_call_agent_center_leaving, slot = AgentPill.Slot.DimmedAvatar),
        )

        private fun stopped(reason: Reason) = SpiralCapsuleEvent.Stopped("uk", "@assistant-bohdan:spiral.md", null, reason)

        val EVENTS = listOf(
            AVAILABLE_EVENT to CapsuleAction.Listen,
            stopped(Reason.Limit) to CapsuleAction.Continue,
            stopped(Reason.Limit) to null,
            stopped(Reason.Owner) to CapsuleAction.Continue,
            stopped(Reason.OwnerLeft) to CapsuleAction.Continue,
            stopped(Reason.Ended) to CapsuleAction.Continue,
            SpiralCapsuleEvent.TranslatingYou("uk", "@assistant-bohdan:spiral.md", null, isConfirmation = false) to CapsuleAction.Change,
            SpiralCapsuleEvent.ToolSwitchedOn("uk") to CapsuleAction.Undo,
            SpiralCapsuleEvent.OwnTranslating("uk", emptyList()) to null,
        )
    }
}
