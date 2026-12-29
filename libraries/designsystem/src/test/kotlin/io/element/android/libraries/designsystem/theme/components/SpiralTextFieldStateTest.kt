/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.theme.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * The field over a presenter's String: what the presenter keeps is what the field shows, whether it takes, cuts, refuses or replaces
 * what the person typed, and typing faster than the presenter answers loses nothing.
 */
class SpiralTextFieldStateTest : RobolectricTest() {
    /**
     * A presenter's text, which takes at most [max] characters of what it is sent, as a name or a report's detail does, or nothing
     * while it is [locked], as a report being sent does.
     */
    private class Presenter(initial: String, private val max: Int = Int.MAX_VALUE, private val locked: Boolean = false) {
        var value by mutableStateOf(initial)
        val sent = mutableListOf<String>()

        fun onValueChange(text: String) {
            sent += text
            if (!locked) value = text.take(max)
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.field(presenter: Presenter): TextFieldState {
        lateinit var state: TextFieldState
        setContent { state = rememberSpiralTextFieldState(presenter.value, presenter::onValueChange) }
        waitForIdle()
        return state
    }

    @Test
    fun `a presenter that cuts what is typed has the field show what it kept, also when its text doesn't move`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val presenter = Presenter(initial = "abcd", max = 5)
            val state = field(presenter)
            // The last character it takes: its text moves
            runOnIdle { state.setTextAndPlaceCursorAtEnd("abcdef") }
            waitForIdle()
            assertThat(presenter.value).isEqualTo("abcde")
            assertThat(state.text.toString()).isEqualTo("abcde")
            // At the limit: its text stays as it was, and the field still goes back to it
            runOnIdle { state.setTextAndPlaceCursorAtEnd("abcdefg") }
            waitForIdle()
            assertThat(presenter.value).isEqualTo("abcde")
            assertThat(state.text.toString()).isEqualTo("abcde")
        }

    @Test
    fun `at the limit, a key typed again after a backspace still goes back to what the presenter kept`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val presenter = Presenter(initial = "abcde", max = 5)
            val state = field(presenter)
            mainClock.autoAdvance = false
            // Three keys inside the presenter's wait: one it cuts, a backspace back to its text, the same key again
            for (text in listOf("abcdef", "abcde", "abcdef")) {
                runOnIdle { state.setTextAndPlaceCursorAtEnd(text) }
                mainClock.advanceTimeByFrame()
            }
            mainClock.autoAdvance = true
            waitForIdle()
            assertThat(presenter.value).isEqualTo("abcde")
            assertThat(state.text.toString()).isEqualTo("abcde")
        }

    @Test
    fun `a presenter that refuses a change has the field show its text`() = runAndroidComposeUiTest<ComponentActivity> {
        val presenter = Presenter(initial = "locked", locked = true)
        val state = field(presenter)
        runOnIdle { state.setTextAndPlaceCursorAtEnd("locked!") }
        waitForIdle()
        assertThat(presenter.sent).containsExactly("locked!")
        assertThat(state.text.toString()).isEqualTo("locked")
    }

    @Test
    fun `a presenter's own new text replaces the field's`() = runAndroidComposeUiTest<ComponentActivity> {
        val presenter = Presenter(initial = "draft")
        val state = field(presenter)
        runOnIdle { state.setTextAndPlaceCursorAtEnd("draft and more") }
        waitForIdle()
        runOnIdle { presenter.value = "" }
        waitForIdle()
        assertThat(state.text.toString()).isEmpty()
        assertThat(presenter.sent).containsExactly("draft and more")
    }

    @Test
    fun `typing a character a frame loses none`() = runAndroidComposeUiTest<ComponentActivity> {
        val presenter = Presenter(initial = "")
        val state = field(presenter)
        mainClock.autoAdvance = false
        for (text in listOf("h", "he", "hel", "hell", "hello")) {
            runOnIdle { state.setTextAndPlaceCursorAtEnd(text) }
            mainClock.advanceTimeByFrame()
        }
        mainClock.autoAdvance = true
        waitForIdle()
        assertThat(state.text.toString()).isEqualTo("hello")
        assertThat(presenter.value).isEqualTo("hello")
        assertThat(presenter.sent.last()).isEqualTo("hello")
    }
}
