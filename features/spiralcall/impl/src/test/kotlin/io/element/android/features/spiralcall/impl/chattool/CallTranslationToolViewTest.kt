/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.chattool

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.impl.language.aLanguageOffer
import io.element.android.features.spiralcall.impl.ui.SpokenLanguagePageState
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallTranslationToolViewTest : RobolectricTest() {
    private val events = mutableListOf<CallTranslationToolEvent>()
    private val on = CallTranslationToolContent.Loaded(
        isOn = true,
        language = "uk",
        languageCatalogName = null,
        isFallbackOn = false,
        blocked = null,
        canChangeLanguage = true,
        isSaving = false,
        isNotSaved = false,
    )

    @Test
    fun `each row says what it is to a screen reader and does it at a tap`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallTranslationToolView(state(on), onBackClick = {}) }
        onNodeWithText("In this chat's calls you listen in Ukrainian").assertExists()
        onNodeWithText("On").assertIsOn().performClick()
        onNodeWithText("Language").performClick()
        onNodeWithText("If nobody translates, my assistant does").assertIsOff().performClick()
        assertThat(events).containsExactly(
            CallTranslationToolEvent.SetOn(false),
            CallTranslationToolEvent.OpenLanguages,
            CallTranslationToolEvent.SetFallback(true),
        ).inOrder()
    }

    @Test
    fun `off, only the switch can be tapped, and a failure is said in the footer's place`() = runAndroidComposeUiTest<ComponentActivity> {
        val off = on.copy(isOn = false, canChangeLanguage = false)
        var shown by mutableStateOf<CallTranslationToolContent>(off)
        setContent { CallTranslationToolView(state(shown), onBackClick = {}) }
        onNodeWithText("Calls in this chat start in the original").assertExists()
        onNodeWithText("Language").assertIsNotEnabled()
        onNodeWithText("If nobody translates, my assistant does").assertIsNotEnabled()
        onNodeWithText("everyone in the chat sees the tool", substring = true).assertExists()
        shown = off.copy(isNotSaved = true)
        waitForIdle()
        onNodeWithText("Couldn't save this yet. Try again later.").assertExists()
        onNodeWithText("everyone in the chat sees the tool", substring = true).assertDoesNotExist()
    }

    @Test
    fun `why the assistant doesn't translate stands at its row, which can be tapped again`() = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf<CallTranslationToolContent>(on)
        setContent { CallTranslationToolView(state(shown), onBackClick = {}) }
        val row = onNodeWithText("If nobody translates, my assistant does")
        mapOf(
            CallTranslationBlock.AiNotAllowed to "AI isn't allowed yet",
            CallTranslationBlock.CapReached to "An agent can have up to 5 tools on in a chat. Turn one off first.",
            CallTranslationBlock.NotHere to "This tool doesn't work in this chat.",
            CallTranslationBlock.NoAssistant to "You have no assistant in this chat.",
        ).forEach { (block, words) ->
            shown = on.copy(blocked = block)
            waitForIdle()
            row.assert(hasText(words)).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertIsOff()
            onNodeWithText("Uses your AI limit").assertDoesNotExist()
            // What the tool does stays said: the rest was kept
            onNodeWithText("everyone in the chat sees the tool", substring = true).assertExists()
        }
        row.performClick()
        assertThat(events).containsExactly(CallTranslationToolEvent.SetFallback(true))
    }

    @Test
    fun `a chat that wasn't read says so and offers Retry, never that it is off, and loading is one word`() = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf<CallTranslationToolContent>(CallTranslationToolContent.Loading)
        setContent { CallTranslationToolView(state(shown), onBackClick = {}) }
        onNodeWithContentDescription("Loading…").assertHasNoClickAction()
        onNodeWithText("On").assertDoesNotExist()
        shown = CallTranslationToolContent.Failed(isReadingAgain = false)
        waitForIdle()
        onNodeWithText("Calls in this chat start in the original").assertDoesNotExist()
        onNodeWithText("On").assertDoesNotExist()
        onNodeWithText("Retry").performClick()
        assertThat(events).containsExactly(CallTranslationToolEvent.Retry)
        // Read again, the message stays, and a second tap asks nothing
        shown = CallTranslationToolContent.Failed(isReadingAgain = true)
        waitForIdle()
        onNodeWithText("Assistants are unavailable right now").assertExists()
        onNodeWithText("Retry").performClick()
        assertThat(events).hasSize(1)
    }

    @Test
    fun `the calls' language page picks its language`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CallTranslationToolView(state(on).copy(languages = SpokenLanguagePageState(aLanguageOffer(), isFailed = false)), onBackClick = {})
        }
        onNodeWithText("I speak").assertDoesNotExist()
        onNodeWithText("German").performClick()
        assertThat(events).containsExactly(CallTranslationToolEvent.PickLanguage("de"))
    }

    // Review (A4a): the sentence over the rows takes one line or three, by its language, the person's and the type's size
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `loading, turning on or off, and another language move no row`() = noRowMoves()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `nor do they at the largest type`() = noRowMoves(fontScale = 2f)

    @Test
    @Config(qualifiers = "fa-w360dp-h800dp")
    fun `nor in Persian, at the largest type too`() {
        noRowMoves()
        noRowMoves(fontScale = 2f)
    }

    private fun noRowMoves(fontScale: Float = 1f) = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf<CallTranslationToolContent>(CallTranslationToolContent.Loading)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                CallTranslationToolView(state(shown), onBackClick = {})
            }
        }
        fun place() = onNodeWithTag(TestTags.spiralCallTranslationRows.value, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val loading = place()
        val off = on.copy(isOn = false, canChangeLanguage = false)
        val shapes = listOf(off, on, on.copy(language = "pt-BR"), on.copy(isSaving = true), off.copy(language = "pt-BR")) +
            CATALOG.map { on.copy(language = it) }
        for (content in shapes) {
            shown = content
            waitForIdle()
            assertWithMessage("$content at $fontScale").that(place()).isEqualTo(loading)
        }
        // Nor the message in their place
        shown = CallTranslationToolContent.Failed(isReadingAgain = false)
        waitForIdle()
        assertThat(place().top).isEqualTo(loading.top)
    }

    // Review (A4a): the spinner took its width from the message, which wrapped again at each tap without a network
    @Test
    @Config(qualifiers = "uk-w360dp-h800dp")
    fun `Retry moves neither its message nor itself`() = retryMovesNothing()

    @Test
    @Config(qualifiers = "fa-w360dp-h800dp")
    fun `nor in Persian`() = retryMovesNothing()

    private fun retryMovesNothing() = runAndroidComposeUiTest<ComponentActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var shown by mutableStateOf<CallTranslationToolContent>(CallTranslationToolContent.Failed(isReadingAgain = false))
        setContent { CallTranslationToolView(state(shown), onBackClick = {}) }
        fun places() = listOf(
            onNodeWithText(context.getString(SpiralStrings.screen_native_call_assistants_unavailable)),
            onNodeWithTag(TestTags.spiralCallTranslationRows.value, useUnmergedTree = true),
        ).map { it.getUnclippedBoundsInRoot() }
        val before = places()
        shown = CallTranslationToolContent.Failed(isReadingAgain = true)
        waitForIdle()
        assertThat(places()).isEqualTo(before)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `a refusal is brought into view on a phone on its side`() = aRefusalIsSeen(fontScale = 1f)

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `a refusal is brought into view at the largest type`() = aRefusalIsSeen(fontScale = 2f)

    private fun aRefusalIsSeen(fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf<CallTranslationToolContent>(on.copy(isSaving = true))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                CallTranslationToolView(state(shown), onBackClick = {})
            }
        }
        val reason = "An agent can have up to 5 tools on in a chat. Turn one off first."
        shown = on.copy(blocked = CallTranslationBlock.CapReached)
        waitForIdle()
        val refusal = onNodeWithText(reason).getUnclippedBoundsInRoot()
        assertThat(refusal.bottom).isAtMost(onRoot().getUnclippedBoundsInRoot().bottom)
        // What was tapped stands above it, or the reason alone fills the page
        onNodeWithText(reason).assertIsDisplayed()
    }

    @Test
    fun `a screen reader hears what the switch turns on`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { CallTranslationToolView(state(on), onBackClick = {}) }
        onNode(isToggleable() and hasContentDescription("Call translation")).assertIsOn()
        onNodeWithText("If nobody translates, my assistant does").assertIsOff()
    }

    private fun state(content: CallTranslationToolContent) =
        CallTranslationToolState(agentName = "Nova", content = content, languages = null, eventSink = events::add)
}

/** The voice catalog's languages (the platform's `domain::language`). */
private val CATALOG = listOf(
    "af ak am ar az be bg bn bs ca cs cy da de el en es et eu fa fi fil fr gl gu ha he hi hr hu hy id is it ja jv ka kk km kn ko lo",
    "lt lv mk ml mn mr ms my nb ne nl pa pl pt-BR pt-PT ro ru rw sd si sk sl sq sr su sv sw ta te th tr uk ur uz vi zh-Hans zh-Hant zu",
).flatMap { it.split(' ') }
