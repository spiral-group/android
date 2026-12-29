/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.feed.impl.composer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

/** The feed composer's keyboard (W12 § 6.4): up while the composer is, gone with it, whichever way it closes. */
class SpiralFeedComposerKeyboardTest : RobolectricTest() {
    private class Keyboard : SoftwareKeyboardController {
        val calls = mutableListOf<String>()

        override fun show() {
            calls += "show"
        }

        override fun hide() {
            calls += "hide"
        }
    }

    private val keyboard = Keyboard()

    @Test
    fun `the keyboard comes up with the composer, and goes as Post closes it, never up again`() = runAndroidComposeUiTest {
        var state by mutableStateOf(aFeedComposerState(text = "Hello"))
        setSafeContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { SpiralFeedComposerView(state) }
        }
        waitForIdle()
        assertThat(keyboard.calls.last()).isEqualTo("show")

        state = aFeedComposerState(text = "Hello", isClosing = true)
        waitForIdle()
        assertThat(keyboard.calls.last()).isEqualTo("hide")
        assertThat(keyboard.calls.count { it == "show" }).isEqualTo(1)
    }

    @Test
    fun `a draft that came back is written on after its words, not before them`() = runAndroidComposeUiTest {
        var state by mutableStateOf(aFeedComposerState(text = ""))
        setSafeContent { SpiralFeedComposerView(state.copy(eventSink = { if (it is FeedComposerEvent.TextChanged) state = state.copy(text = it.text) })) }
        waitForIdle()
        // Read from the disk once the page is there
        state = state.copy(text = "Half a thought")
        onNodeWithTag(TestTags.spiralFeedComposerText.value).performTextInput(" more")
        onNodeWithTag(TestTags.spiralFeedComposerText.value).assertTextEquals("Half a thought more")
    }

    @Test
    fun `the keyboard goes with the page, whatever closed it`() = runAndroidComposeUiTest {
        var shown by mutableStateOf(true)
        setSafeContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                if (shown) SpiralFeedComposerView(aFeedComposerState(text = "Hello"))
            }
        }
        waitForIdle()
        keyboard.calls.clear()

        shown = false
        waitForIdle()
        assertThat(keyboard.calls).containsExactly("hide")
    }

    @Test
    fun `the rules sheet takes the keyboard down, and agreeing doesn't bring it back over a closing page`() = runAndroidComposeUiTest {
        var state by mutableStateOf(aFeedComposerState(text = "Hello"))
        setSafeContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { SpiralFeedComposerView(state) }
        }
        waitForIdle()
        state = aFeedComposerState(text = "Hello", rules = FeedRulesSheetState(isAccepting = true, hasFailed = false))
        waitForIdle()
        assertThat(keyboard.calls.last()).isEqualTo("hide")

        // Agreed: the sheet goes and the post is sent in the same turn, so the page is already closing
        state = aFeedComposerState(text = "Hello", isClosing = true)
        waitForIdle()
        assertThat(keyboard.calls.count { it == "show" }).isEqualTo(1)
        assertThat(keyboard.calls.last()).isEqualTo("hide")
    }
}
