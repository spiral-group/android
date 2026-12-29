/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.language.aLanguageOffer
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 文A button, its menu, the capsule and the language page drawn: what TalkBack reads and what a tap does (W8 § 7.2–7.4). */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallTranslationViewTest : RobolectricTest() {
    private val events = mutableListOf<CallScreenEvent>()
    private var state by mutableStateOf(aCallScreenState(PRESENT))
    private val haptics = mutableListOf<HapticFeedbackType>()

    @Test
    fun `the button says what it is, the language heard and that one is new, and is big enough to tap`() = screen(
        aCallScreenState(PRESENT, translate = aTranslateButtonState(UKRAINIAN, hasNewLanguage = true)),
    ) {
        onNodeWithContentDescription("Listen to the call")
            .assert(hasStateDescription("Listening in Ukrainian, A new language is available"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun `the menu opens on a tap, its languages are then seen, and a choice is made and closes it`() = screen(
        aCallScreenState(PRESENT, translate = aTranslateButtonState()),
    ) {
        assertThat(events).isEmpty()
        onNodeWithContentDescription("Listen to the call").performClick()
        waitForIdle()
        assertThat(events).containsExactly(CallScreenEvent.TranslateMenuShown)
        onNode(hasText("Original")).assertIsSelected()
        onNodeWithText("From Bohdan · free").assertExists()
        onNode(hasText("Add your translation…")).assertDoesNotExist()
        onNode(hasText("From Bohdan · free")).performClick()
        waitForIdle()
        assertThat(events.last()).isEqualTo(CallScreenEvent.Listen("uk"))
        onNodeWithText("Original").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "fa")
    fun `a stopped language's two halves join with the language's separator`() = screen(
        aCallScreenState(PRESENT, translate = aTranslateButtonState(menu = listOf(TranslateMenuRow.Stopped(LanguageLabel("uk", "UA"), canContinue = true)))),
    ) {
        val context = RuntimeEnvironment.getApplication()
        onNodeWithContentDescription(context.getString(SpiralStrings.screen_native_call_translate_menu_title)).performClick()
        val stopped = context.getString(SpiralStrings.screen_native_call_capsule_stopped)
        val goOn = context.getString(SpiralStrings.screen_native_call_capsule_continue)
        onNodeWithText("$stopped\u060C $goOn").assertExists()
    }

    @Test
    fun `I speak offers the likely languages at once and the whole list, in the same menu`() = screen(
        aCallScreenState(PRESENT, translate = aTranslateButtonState()),
    ) {
        onNodeWithContentDescription("Listen to the call").performClick()
        onNodeWithText("I speak").performClick()
        onNodeWithText("Ukrainian").assertIsSelected()
        onNodeWithText("Polish").performClick()
        waitForIdle()
        assertThat(events.last()).isEqualTo(CallScreenEvent.Speak("pl"))

        onNodeWithContentDescription("Listen to the call").performClick()
        onNodeWithText("I speak").performClick()
        onNodeWithText("Other language…").performClick()
        waitForIdle()
        assertThat(events.last()).isEqualTo(CallScreenEvent.ShowSpokenLanguages)
    }

    @Test
    fun `the capsule is announced once with a tick, moves nothing, and stays off the controls`() = screen(aCallScreenState(PRESENT, audioRoutes = SPEAKER)) {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService<AccessibilityManager>())
        manager.setEnabled(true)
        val hangUp = onNodeWithContentDescription("End call").getBoundsInRoot()
        val name = onNodeWithText("Mira Testova").getBoundsInRoot()

        state = state.copy(capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen))
        waitForIdle()
        assertThat(announcements(manager.sentAccessibilityEvents)).containsExactly("Bohdan's assistant. Translation into Ukrainian is available")
        assertThat(haptics).hasSize(1)
        assertThat(onNodeWithContentDescription("End call").getBoundsInRoot()).isEqualTo(hangUp)
        assertThat(onNodeWithText("Mira Testova").getBoundsInRoot()).isEqualTo(name)
        assertThat(onNodeWithText("Listen").getBoundsInRoot().bottom).isLessThan(hangUp.top)

        // The same event again, its state made anew: nothing more is said
        state = state.copy(capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen, owner = "Bohdana"))
        waitForIdle()
        assertThat(announcements(manager.sentAccessibilityEvents)).hasSize(1)
        assertThat(haptics).hasSize(1)

        onNodeWithText("Listen").performClick()
        assertThat(events).containsExactly(CallScreenEvent.RunCapsuleAction(1))
    }

    @Test
    fun `a capsule that shows through a rotation isn't told twice`() = runAndroidComposeUiTest<ComponentActivity> {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService<AccessibilityManager>())
        manager.setEnabled(true)
        val rotation = StateRestorationTester(this)
        rotation.setContent { CapsuleArrival(aCapsuleState(AVAILABLE, CapsuleAction.Listen), isAtEar = true) }
        rotation.emulateSaveAndRestore()
        waitForIdle()
        assertThat(announcements(manager.sentAccessibilityEvents)).hasSize(1)
    }

    // The screen isn't made again as the phone turns: the capsule goes from the stage into the head
    @Test
    fun `a capsule that shows as the phone turns on its side isn't told twice`() = runAndroidComposeUiTest<ComponentActivity> {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService<AccessibilityManager>())
        manager.setEnabled(true)
        var size by mutableStateOf(IntSize(400, 900))
        setContent {
            val window = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize = size
            }
            CompositionLocalProvider(LocalWindowInfo provides window, LocalDensity provides Density(1f)) {
                CallScreenView(
                    state = aCallScreenState(PRESENT, capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen)),
                    onMinimise = {},
                    onOpenSettings = {},
                    video = { _, _, _ -> },
                )
            }
        }
        waitForIdle()
        runOnUiThread { size = IntSize(900, 400) }
        waitForIdle()
        onNodeWithText("Listen").assertExists()
        assertThat(announcements(manager.sentAccessibilityEvents)).hasSize(1)
    }

    @Test
    fun `at the ear, or with nothing to do, the capsule doesn't tick`() = screen(aCallScreenState(PRESENT)) {
        state = state.copy(capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen))
        waitForIdle()
        state = state.copy(audioRoutes = SPEAKER, capsule = aCapsuleState(AVAILABLE).copy(id = 2))
        waitForIdle()
        assertThat(haptics).isEmpty()
    }

    @Test
    fun `each stop says whose translation it was and why, and a tap opens the assistants only where there are some`() {
        val words = mapOf(
            SpiralCapsuleEvent.Stopped.Reason.Owner to "Bohdan · turned it off",
            SpiralCapsuleEvent.Stopped.Reason.OwnerLeft to "Bohdan · left the call",
            SpiralCapsuleEvent.Stopped.Reason.Limit to "Bohdan · their AI limit ran out",
            SpiralCapsuleEvent.Stopped.Reason.Ended to "Bohdan's assistant",
        )
        screen(aCallScreenState(PRESENT)) {
            for ((reason, who) in words) {
                state = state.copy(capsule = aCapsuleState(SpiralCapsuleEvent.Stopped("uk", "@h:h", null, reason)).copy(id = reason.ordinal + 1L))
                waitForIdle()
                onNodeWithText(who).assertExists()
                onNodeWithText("Continue").assertDoesNotExist()
            }
            onNodeWithText("Translation stopped").performClick()
            assertThat(events).isEmpty()
            state = state.copy(capsule = state.capsule?.copy(canOpen = true))
            waitForIdle()
            // One button that says all of it
            onNode(hasClickAction() and hasText("Translation stopped") and hasText("Bohdan's assistant")).performClick()
            assertThat(events).containsExactly(CallScreenEvent.OpenOwnAssistant)
        }
    }

    // Review (V1, V2): nothing in the head or under it moves when the button comes, widens or goes
    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `on a narrow phone a video call is laid out the same with the button and without it`() = headStays()

    @Test
    @Config(qualifiers = "w411dp-h890dp")
    fun `on a wide phone a video call's name and REC stay where they are at every moment the button comes, widens and goes`() = headStays()

    @Test
    @Config(qualifiers = "w411dp-h890dp")
    fun `an audio call's REC stays where it is when the button comes`() = screen(aCallScreenState(PRESENT, isRecording = true)) {
        val rec = onNodeWithContentDescription("This call is being recorded").getBoundsInRoot()
        state = state.copy(translate = aTranslateButtonState())
        waitForIdle()
        assertThat(onNodeWithContentDescription("This call is being recorded").getBoundsInRoot()).isEqualTo(rec)
    }

    private fun headStays() {
        val video = VideoSource("@mira:spiral.md:PIXEL", "TR_remote", isLocal = false)
        screen(aCallScreenState(PRESENT, isRecording = true, remoteVideo = video)) {
            fun placed() = listOf(
                onNodeWithText("Mira Testova").getBoundsInRoot(),
                onNodeWithContentDescription("This call is being recorded").getBoundsInRoot(),
                onNodeWithContentDescription("Mira Testova").getBoundsInRoot(),
            )
            val before = placed()
            mainClock.autoAdvance = false
            for (translate in listOf(aTranslateButtonState(), aTranslateButtonState(UKRAINIAN), aTranslateButtonState(), null)) {
                state = state.copy(translate = translate)
                repeat(30) {
                    mainClock.advanceTimeByFrame()
                    assertThat(placed()).isEqualTo(before)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the capsule takes the pill's place, up from its foot, and gives it back`() = inThePillsPlace()

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `the capsule takes the pill's place, 320 dp in Ukrainian`() = inThePillsPlace()

    @Test
    @Config(qualifiers = "ar-w360dp-h740dp", fontScale = 2f)
    fun `the capsule takes the pill's place, right to left at 200 %`() = inThePillsPlace()

    private fun inThePillsPlace() {
        val assistants = withAssistants(anAssistantsPillState())
        val texts = RuntimeEnvironment.getApplication()
        val pill = texts.getString(SpiralStrings.screen_native_call_agent_pill_your_assistant)
        val listen = texts.getString(SpiralStrings.screen_native_call_capsule_listen)
        val end = texts.getString(SpiralStrings.a11y_native_call_end)
        screen(aCallScreenState(PRESENT, assistants = assistants)) {
            fun placed() = listOf(onNodeWithText("Mira Testova").getBoundsInRoot(), onNodeWithContentDescription(end).getBoundsInRoot())
            val before = placed()
            val place = onNodeWithContentDescription(pill).getBoundsInRoot()
            state = state.copy(capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen))
            waitForIdle()
            assertThat(placed()).isEqualTo(before)
            // One thing in the place at a time, for a finger and a screen reader too
            onNodeWithContentDescription(pill).assertDoesNotExist()
            val button = onNodeWithText(listen).getBoundsInRoot()
            assertThat(button.bottom.value).isAtMost(place.bottom.value)
            assertThat(button.bottom.value).isAtLeast(place.top.value)
            // The assistant leaves under the event: nothing moves by the button a finger reaches for, and the row closes after it
            state = state.copy(assistants = withAssistants())
            waitForIdle()
            assertThat(placed()).isEqualTo(before)
            assertThat(onNodeWithText(listen).getBoundsInRoot()).isEqualTo(button)
            state = state.copy(assistants = assistants)
            waitForIdle()
            state = state.copy(capsule = null)
            waitForIdle()
            assertThat(onNodeWithContentDescription(pill).getBoundsInRoot()).isEqualTo(place)
            assertThat(placed()).isEqualTo(before)
        }
    }

    @Test
    fun `in a group the capsule stands over the controls, and never covers the name and the timer`() {
        val seat = SeatState(
            userId = "@mira:h",
            name = "Mira",
            avatarName = "Mira",
            avatarUrl = null,
            isLocal = false,
            isSpeaking = false,
            isMuted = false,
            note = null,
            video = null,
            isStreamPaused = false,
            heardIn = null,
        )
        val group = GroupCallState(seat, persistentListOf(seat.copy(userId = "@me:h", name = null, isLocal = true)), hasVideo = false)
        screen(aCallScreenState(PRESENT, title = "Family", group = group)) {
            val status = onNodeWithText("2 people", substring = true).getBoundsInRoot()
            state = state.copy(capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen))
            waitForIdle()
            assertThat(onNodeWithText("2 people", substring = true).getBoundsInRoot()).isEqualTo(status)
            assertThat(onNodeWithText("Bohdan's assistant").getBoundsInRoot().top).isAtLeast(status.bottom)
            assertThat(onNodeWithText("Listen").getBoundsInRoot().bottom).isLessThan(onNodeWithContentDescription("End call").getBoundsInRoot().top)
        }
    }

    // Review (V5): no name is said that nobody read
    @Test
    fun `a capsule whose people aren't known says what happened and invents nobody`() = screen(aCallScreenState(PRESENT)) {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService<AccessibilityManager>())
        manager.setEnabled(true)
        val unknown = CapsuleAgent("@assistant-bohdan:spiral.md", null, null)
        state = state.copy(capsule = aCapsuleState(AVAILABLE, owner = null, agent = unknown))
        waitForIdle()
        state = state.copy(capsule = aCapsuleState(SpiralCapsuleEvent.OwnTranslating("uk", listOf("@x:h")), owner = null, agent = null).copy(id = 2))
        waitForIdle()
        assertThat(announcements(manager.sentAccessibilityEvents)).containsExactly(
            "Translation into Ukrainian is available",
            "Your assistant. Translating into Ukrainian",
        ).inOrder()
        onNodeWithText("ssistant-bohdan", substring = true).assertDoesNotExist()
    }

    // Review (V6): on its side with the keyboard up, there is room for the results
    @Test
    fun `where the page is low, a search leaves the title behind and its results show`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            Box(Modifier.height(170.dp)) { SpokenLanguagePage(SpokenLanguagePageState(aLanguageOffer(), isFailed = false), eventSink = events::add) }
        }
        onNodeWithText("I speak").assertIsDisplayed()
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performClick()
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("e")
        waitForIdle()
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).assertIsDisplayed()
        onNodeWithText("English").assertIsDisplayed()
        onNodeWithText("I speak").assertIsNotDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `whoever is heard translated is said so`() = screen(aCallScreenState(PRESENT, heardIn = UKRAINIAN)) {
        onNodeWithContentDescription("You hear them in Ukrainian").assertExists()
    }

    @Test
    fun `in picture-in-picture nothing of the translation shows`() = runAndroidComposeUiTest<ComponentActivity> {
        val translated = aCallScreenState(
            PRESENT,
            translate = aTranslateButtonState(UKRAINIAN),
            capsule = aCapsuleState(AVAILABLE, CapsuleAction.Listen),
            spokenLanguages = SpokenLanguagePageState(aLanguageOffer(), isFailed = false),
            heardIn = UKRAINIAN,
        )
        setContent { CallScreenView(state = translated, onMinimise = {}, onOpenSettings = {}, isInPip = true, video = { _, _, _ -> }) }
        onNodeWithText("Mira Testova").assertExists()
        onNodeWithContentDescription("Listen to the call").assertDoesNotExist()
        onNodeWithContentDescription("You hear them in Ukrainian").assertDoesNotExist()
        onNodeWithText("Listen").assertDoesNotExist()
        onNodeWithText("I speak").assertDoesNotExist()
    }

    @Test
    fun `the language page picks at a tap, searches in all, and tries a failed read again`() = runAndroidComposeUiTest<ComponentActivity> {
        var page by mutableStateOf(SpokenLanguagePageState(offer = null, isFailed = true))
        setContent { SpokenLanguagePage(page, eventSink = events::add) }
        onNodeWithText("Retry").performClick()
        assertThat(events).containsExactly(CallScreenEvent.RetryLanguages)
        page = SpokenLanguagePageState(offer = null, isFailed = false)
        waitForIdle()
        onNodeWithContentDescription("Loading…").assertExists()

        page = SpokenLanguagePageState(aLanguageOffer(), isFailed = false)
        waitForIdle()
        onNodeWithText("Suggested").assertExists()
        onNodeWithText("Ukrainian").assertIsSelected()
        onNode(hasText("English") and hasText("Phone language")).assertExists()
        onNodeWithText("Search languages", useUnmergedTree = true).performClick()
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("deutsch")
        waitForIdle()
        onNodeWithText("Suggested").assertDoesNotExist()
        onNodeWithText("German").performClick()
        assertThat(events.last()).isEqualTo(CallScreenEvent.Speak("de"))
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("zzz")
        waitForIdle()
        onNodeWithText("No languages match your search.").assertExists()
    }

    private fun screen(first: CallScreenState, test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        state = first
        setContent {
            CompositionLocalProvider(
                LocalHapticFeedback provides object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        haptics += hapticFeedbackType
                    }
                },
            ) {
                CallScreenView(
                    state = state.copy(eventSink = events::add),
                    onMinimise = {},
                    onOpenSettings = {},
                    elapsedRealtime = { 1_000_000L },
                    video = { _, _, _ -> },
                )
            }
        }
        test()
    }

    private fun announcements(sent: List<AccessibilityEvent>) =
        sent.filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString() }

    private companion object {
        val PRESENT = CallStatus.Present(people = 2, agents = 1)
        val SPEAKER = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Speaker)
        val AVAILABLE = SpiralCapsuleEvent.Available("uk", "@assistant-bohdan:spiral.md", "@bohdan:spiral.md")
    }
}
