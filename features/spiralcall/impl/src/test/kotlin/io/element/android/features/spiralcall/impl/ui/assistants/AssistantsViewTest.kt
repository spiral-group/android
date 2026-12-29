/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.ui.CallScreenEvent
import io.element.android.features.spiralcall.impl.ui.CallScreenState
import io.element.android.features.spiralcall.impl.ui.CallScreenView
import io.element.android.features.spiralcall.impl.ui.CallStatus
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.features.spiralcall.impl.ui.UKRAINIAN
import io.element.android.features.spiralcall.impl.ui.aCallScreenState
import io.element.android.features.spiralcall.impl.ui.aTranslateButtonState
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.test.spiral.calls.aDockButton
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The pill and the sheet drawn: what TalkBack reads of them, what a tap does, and that nothing in the head moves. */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantsViewTest : RobolectricTest() {
    private val events = mutableListOf<AssistantsEvent>()
    private var state by mutableStateOf(aCallScreenState(PRESENT))

    @Test
    fun `the pill says whose assistant does what, opens the sheet, and is big enough to tap`() = screen(call(anAssistantsPillState())) {
        onNodeWithContentDescription("Your assistant")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertThat(events).containsExactly(AssistantsEvent.OpenFromPill)
    }

    @Test
    fun `with no assistant in the call «Assistant» among the controls opens the sheet, and there is no pill`() = screen(call(pill = null)) {
        onNodeWithContentDescription("Your assistant").assertDoesNotExist()
        onNodeWithContentDescription("Agents in this call").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        assertThat(events).containsExactly(AssistantsEvent.Open)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `a recording and a translation that start don't move the pill to another row`() = screen(call(anAssistantsPillState())) {
        val top = onNodeWithContentDescription("Your assistant").getBoundsInRoot().top
        state = call(anAssistantsPillState()).copy(isRecording = true, translate = aTranslateButtonState())
        waitForIdle()
        assertThat(onNodeWithContentDescription("Your assistant").getBoundsInRoot().top).isEqualTo(top)
        // Nor does it lie over them
        assertThat(onNodeWithContentDescription("Your assistant").getBoundsInRoot().top)
            .isAtLeast(onNodeWithContentDescription("Listen to the call").getBoundsInRoot().bottom)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `on a narrow screen the pill has a row of its own under the buttons, from the first frame`() = screen(call(anAssistantsPillState())) {
        val alone = onNodeWithContentDescription("Your assistant").getBoundsInRoot()
        assertThat(alone.top).isAtLeast(onNodeWithContentDescription("Back to the chat, call continues").getBoundsInRoot().bottom)
        state = call(anAssistantsPillState()).copy(isRecording = true, translate = aTranslateButtonState())
        waitForIdle()
        assertThat(onNodeWithContentDescription("Your assistant").getBoundsInRoot()).isEqualTo(alone)
    }

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `beside REC and a language the pill's words stay whole, and its glyphs give way`() {
        val line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_translating)
        val pill = anAssistantsPillState(line = line, chip = AgentPill.Chip.Translation(listOf("UA"), more = 0), others = 1)
        screen(call(pill).copy(isRecording = true, translate = aTranslateButtonState(UKRAINIAN))) {
            val shown = mutableListOf<TextLayoutResult>()
            onNodeWithText("Перекладає", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(shown) }
            assertThat(shown.single().isLineEllipsized(0)).isFalse()
        }
    }

    @Test
    fun `each of the four buttons says its name and whether it is on, and a tap is its job's`() = screen(sheet(ASSISTANTS_TRANSLATING)) {
        onNodeWithContentDescription("Translation").assertIsOn().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        onNodeWithContentDescription("Talk").assertIsNotEnabled()
        onNodeWithContentDescription("Notes").performClick()
        assertThat(events).containsExactly(AssistantsEvent.TapJob(AssistantJob.Summary))
        onNodeWithText("Stop translation").performClick()
        assertThat(events.last()).isEqualTo(AssistantsEvent.Do(AssistantsAction.StopTranslation))
    }

    @Test
    fun `the head's menu leads to the profile and my limit, and takes mine out only of a call it is in`() {
        screen(sheet(ASSISTANTS_LISTENING)) {
            for ((label, event) in listOf(
                "Assistant's profile" to AssistantsEvent.Do(AssistantsAction.OpenProfile("mine")),
                "My limit" to AssistantsEvent.Do(AssistantsAction.OpenLimit("mine")),
                "Remove from call" to AssistantsEvent.AskRemove,
            )) {
                onNodeWithContentDescription("More").performClick()
                onNodeWithText(label).assertHeightIsAtLeast(48.dp).performClick()
                waitForIdle()
                assertThat(events.last()).isEqualTo(event)
                onNodeWithText(label).assertDoesNotExist()
            }
            state = sheet(ASSISTANTS_NOT_IN_CALL)
            waitForIdle()
            onNodeWithContentDescription("More").performClick()
            onNodeWithText("My limit").assertExists()
            onNodeWithText("Remove from call").assertDoesNotExist()
        }
    }

    @Test
    fun `Back leaves a page of the sheet for the one before, and the sheet itself from its first`() {
        val others = ASSISTANTS_LISTENING.copy(page = AssistantsPage.InTheCall)
        screen(sheet(others)) {
            fun back() = runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
            back()
            waitForIdle()
            assertThat(events).containsExactly(AssistantsEvent.Back)
            // A question on the first page is taken back, and the sheet stays
            state = sheet(ASSISTANTS_RECORD_ASKED)
            waitForIdle()
            back()
            waitForIdle()
            assertThat(events).containsExactly(AssistantsEvent.Back, AssistantsEvent.Back)
            state = sheet(ASSISTANTS_LISTENING.copy(question = AssistantsQuestion.Start(AssistantJob.Translation, agentUserId = null)))
            waitForIdle()
            back()
            waitForIdle()
            assertThat(events.last()).isEqualTo(AssistantsEvent.Close)
        }
    }

    @Test
    fun `a busy button says so and takes no tap, a covered one says it records and does`() {
        val busy = aDockButton(AssistantJob.Summary, isBusy = true)
        val covered = aDockButton(AssistantJob.Recording, isEnabled = false, cover = RecordingCover.Phase.Recording)
        val dock = AssistantsDockState(listOf(busy, covered).toImmutableList(), isInteractive = true, coverAgent = null, refusedFor = null, waitsFor = null)
        screen(sheet(ASSISTANTS_LISTENING.copy(dock = dock))) {
            onNodeWithContentDescription("Notes").assert(hasStateDescription("Please wait…")).assertIsNotEnabled()
            onNodeWithContentDescription("Recording").assert(hasStateDescription("Recording")).performClick()
            assertThat(events).containsExactly(AssistantsEvent.TapJob(AssistantJob.Recording))
        }
    }

    @Test
    fun `a red button says why, a ringed one what it waits for, and on the way none looks open to a tap`() {
        val dock = AssistantsDockState(
            buttons = listOf(aDockButton(AssistantJob.Translation, isRefused = true), aDockButton(AssistantJob.Recording, isPending = true)).toImmutableList(),
            isInteractive = true,
            coverAgent = null,
            refusedFor = SheetText.of(SpiralStrings.screen_native_call_assistants_limit_title),
            waitsFor = SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_title),
        )
        screen(sheet(ASSISTANTS_LISTENING.copy(dock = dock))) {
            onNodeWithContentDescription("Translation").assert(hasStateDescription("Translation limit reached"))
            onNodeWithContentDescription("Recording").assert(hasStateDescription("Record the call?"))
        }
    }

    @Test
    fun `what the sheet asks or explains is announced as it opens, once`() = screen(sheet(ASSISTANTS_LISTENING)) {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService<AccessibilityManager>())
        manager.setEnabled(true)
        state = sheet(ASSISTANTS_RECORD_ASKED)
        waitForIdle()
        state = sheet(ASSISTANTS_RECORD_ASKED.copy(isStatusCritical = true))
        waitForIdle()
        val said = manager.sentAccessibilityEvents.filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString() }
        assertThat(said).hasSize(1)
        assertThat(said.single()).startsWith("Record the call?. ")
    }

    @Test
    fun `a button whose write is out takes no second tap`() {
        val busy = ASSISTANTS_TRANSLATING.blocks.map { if (it is AssistantsBlock.Action) it.copy(isBusy = true) else it }
        screen(sheet(ASSISTANTS_TRANSLATING.copy(blocks = busy.toImmutableList()))) {
            onNodeWithText("Stop translation").performClick()
            assertThat(events).isEmpty()
        }
    }

    @Test
    fun `news of mine is announced once, with the sheet closed too`() = screen(call(anAssistantsPillState())) {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService<AccessibilityManager>())
        manager.setEnabled(true)
        val news = AssistantsNews(1, SheetText.of(SpiralStrings.screen_native_call_assistants_error_left))
        state = call(anAssistantsPillState(), news = news)
        waitForIdle()
        state = call(anAssistantsPillState(others = 1), news = news)
        waitForIdle()
        val said = manager.sentAccessibilityEvents.filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString() }
        assertThat(said).containsExactly("Your assistant has left the call")
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `a language too long to stand beside its name goes under it, whole, and moves nothing under it`() {
        fun pocket(language: LanguageLabel) = sheet(
            ASSISTANTS_TRANSLATING.copy(
                blocks = persistentListOf(AssistantsBlock.PocketSide(isMine = false, language), AssistantsBlock.Caption(SheetText.Plain("under it"))),
            )
        )
        screen(pocket(UKRAINIAN)) {
            fun under() = onNodeWithText("under it", useUnmergedTree = true).getBoundsInRoot()
            val beside = onNodeWithText("Людина поруч", useUnmergedTree = true).getBoundsInRoot()
            val before = under()
            assertThat(onNodeWithText("Українська", useUnmergedTree = true).getBoundsInRoot().left).isGreaterThan(beside.right)
            state = pocket(LanguageLabel("zh-Hant", "ZH", "Chinese (Traditional)"))
            waitForIdle()
            val name = onNodeWithText("Людина поруч", useUnmergedTree = true).getBoundsInRoot()
            assertThat(name.bottom - name.top).isEqualTo(beside.bottom - beside.top)
            assertThat(onNodeWithText("Китайська", substring = true, useUnmergedTree = true).getBoundsInRoot().top).isAtLeast(name.bottom)
            assertThat(under()).isEqualTo(before)
        }
    }

    private fun call(pill: AssistantsPillState?, news: AssistantsNews? = null) =
        aCallScreenState(PRESENT, assistants = withAssistants(pill).copy(news = news))

    private fun sheet(page: AssistantsPageState) =
        aCallScreenState(PRESENT, assistants = withAssistants(anAssistantsPillState(others = 3)).copy(sheet = page))

    private fun screen(first: CallScreenState, test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        state = first
        setContent {
            CallScreenView(
                state = state.copy(eventSink = { (it as? CallScreenEvent.Assistants)?.let { sent -> events += sent.event } }),
                onMinimise = {},
                onOpenSettings = {},
                elapsedRealtime = { 1_000_000L },
                video = { _, _, _ -> },
            )
        }
        waitForIdle()
        test()
    }

    private companion object {
        val PRESENT = CallStatus.Present(people = 2, agents = 1)
    }
}
