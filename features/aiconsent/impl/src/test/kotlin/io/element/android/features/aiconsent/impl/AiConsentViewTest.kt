/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.aiconsent.impl

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.assertNodeWithTextIsDisplayed
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class AiConsentViewTest : RobolectricTest() {
    @Test
    fun `Back does nothing, the person answers`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AiConsentEvent>(expectEvents = false)
        setContent { AiConsentView(state = anAiConsentState(eventSink = events)) }
        activity!!.onBackPressedDispatcher.onBackPressed()
        waitForIdle()
        assertThat(activity!!.isFinishing).isFalse()
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_ai_consent_prompt_title)
    }

    @Test
    fun `over a tool's arm a line names the tool above the question, and Back is Not now`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AiConsentEvent>()
        setContent { AiConsentView(state = anAiConsentState(toolName = SpiralStrings.screen_arm_tool_kind_simplify, eventSink = events)) }
        val tool = activity!!.getString(SpiralStrings.screen_arm_tool_kind_simplify)
        onNodeWithTag(TestTags.spiralAiConsentToolContext.value)
            .assertTextEquals(activity!!.getString(SpiralStrings.screen_ai_consent_prompt_tool_context, tool))
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_ai_consent_prompt_title)
        activity!!.onBackPressedDispatcher.onBackPressed()
        events.assertSingle(AiConsentEvent.NotNow)
    }

    // Hardening (tools AI consent review): Back while Allow saves can't cancel a grant the save records anyway; it is held, the
    // saving shown on Allow, and the save's outcome answers
    @Test
    fun `over a tool's arm Back while Allow is saving is held, and says nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AiConsentEvent>(expectEvents = false)
        setContent {
            AiConsentView(state = anAiConsentState(toolName = SpiralStrings.screen_arm_tool_kind_simplify, submit = AsyncAction.Loading, eventSink = events))
        }
        activity!!.onBackPressedDispatcher.onBackPressed()
        waitForIdle()
        assertThat(activity!!.isFinishing).isFalse()
        onNodeWithTag(TestTags.spiralAiConsentAllow.value).assertIsNotEnabled()
        val saving = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate) and hasAnyAncestor(hasTestTag(TestTags.spiralAiConsentAllow.value))
        onNode(saving, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the first run has no line naming a tool`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AiConsentView(state = anAiConsentState()) }
        onNodeWithTag(TestTags.spiralAiConsentToolContext.value).assertDoesNotExist()
    }

    @Test
    fun `Allow and Not now send their event`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AiConsentEvent>()
        setContent { AiConsentView(state = anAiConsentState(eventSink = events)) }
        onNodeWithTag(TestTags.spiralAiConsentAllow.value).performScrollToAndClick()
        onNodeWithTag(TestTags.spiralAiConsentNotNow.value).performScrollToAndClick()
        events.assertList(listOf(AiConsentEvent.Allow, AiConsentEvent.NotNow))
    }

    @Test
    fun `the buttons are off while saving and once answered`() = runAndroidComposeUiTest<ComponentActivity> {
        var current by mutableStateOf(anAiConsentState())
        setContent { AiConsentView(state = current) }
        onNodeWithTag(TestTags.spiralAiConsentAllow.value).assertIsEnabled()
        onNodeWithTag(TestTags.spiralAiConsentNotNow.value).assertIsEnabled()
        for (state in listOf(anAiConsentState(submit = AsyncAction.Loading), anAiConsentState(isAnswered = true))) {
            current = state
            waitForIdle()
            onNodeWithTag(TestTags.spiralAiConsentAllow.value).assertIsNotEnabled()
            onNodeWithTag(TestTags.spiralAiConsentNotNow.value).assertIsNotEnabled()
        }
    }

    @Test
    fun `a failed save says so, and OK dismisses it`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AiConsentEvent>()
        setContent { AiConsentView(state = anAiConsentState(submit = AsyncAction.Failure(IllegalStateException()), eventSink = events)) }
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_ai_consent_prompt_failed)
        onNode(hasText(activity!!.getString(CommonStrings.action_ok))).performClick()
        events.assertSingle(AiConsentEvent.DismissError)
    }

    @Test
    fun `a screen reader reaches Allow only after everything the consent says`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AiConsentView(state = anAiConsentState()) }
        val order = onRoot(useUnmergedTree = false).fetchSemanticsNode().flatten().map { node ->
            val tag = node.config.getOrElse(SemanticsProperties.TestTag) { "" }
            val text = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
            tag.ifEmpty { text.joinToString() }
        }
        val allow = order.indexOf(TestTags.spiralAiConsentAllow.value)
        listOf(
            SpiralStrings.screen_ai_consent_prompt_title,
            SpiralStrings.screen_ai_consent_prompt_content,
            SpiralStrings.screen_ai_consent_prompt_privacy_policy,
            SpiralStrings.screen_ai_consent_prompt_openai,
            SpiralStrings.screen_ai_consent_prompt_google,
            SpiralStrings.screen_ai_consent_prompt_decline,
        ).forEach { res ->
            val text = activity!!.getString(res)
            val at = order.indexOfFirst { text in it }
            assertWithMessage(text).that(at).isAtLeast(0)
            assertWithMessage(text).that(at).isLessThan(allow)
        }
    }

    private fun SemanticsNode.flatten(): List<SemanticsNode> = listOf(this) + children.flatMap { it.flatten() }

    private fun SemanticsNodeInteraction.performScrollToAndClick() {
        performScrollTo()
        performClick()
    }
}
