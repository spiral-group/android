/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.theme.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest

/**
 * A [TextFieldState] for a field whose text a presenter keeps as a String: what the person types goes to [onValueChange], and a
 * [value] the presenter sets on its own (a reset, a loaded draft) replaces the text, and so does the one it keeps when it cuts or
 * refuses what was typed. Element's text fields take only a [TextFieldState] since 26.12.3; Spiral's presenters keep their String
 * state and events.
 */
@Composable
fun rememberSpiralTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = rememberTextFieldState(value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    // What this field sent and the presenter may not have answered yet: such a value coming back is not a change of its own
    val sent = remember { ArrayDeque<String>() }
    LaunchedEffect(state, value) {
        val index = sent.indexOf(value)
        if (index >= 0) {
            repeat(index + 1) { sent.removeFirst() }
        } else if (state.text.toString() != value) {
            sent.clear()
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collectLatest { text ->
            if (text != currentValue) {
                // A text sent last and not answered yet (typed again after a backspace to the presenter's) isn't sent twice, and
                // still waits for the presenter below
                if (sent.lastOrNull() != text) {
                    sent.addLast(text)
                    currentOnValueChange(text)
                }
                // A presenter answers in the frame it is sent in. One that cut or refused the text and kept what it had
                // (a name at its limit, a report being sent) moves no value for the effect above: the field goes back to it here.
                // Typing on cancels this wait, so a character typed meanwhile is never undone.
                repeat(PRESENTER_FRAMES) { withFrameNanos { } }
                if (state.text.toString() == text && currentValue != text) {
                    sent.clear()
                    state.setTextAndPlaceCursorAtEnd(currentValue)
                }
            }
        }
    }
    return state
}

// The frame the text is sent in and the one its answer is composed in
private const val PRESENTER_FRAMES = 2
