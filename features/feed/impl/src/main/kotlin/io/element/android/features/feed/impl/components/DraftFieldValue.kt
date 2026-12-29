/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** What a text field shows, and what it calls with each edit and each move of the cursor. */
internal class DraftFieldValue(val value: TextFieldValue, val onValueChange: (TextFieldValue) -> Unit)

/**
 * The state's [text] with the field's own cursor over it. A text the field didn't type, as a draft that came back, has the cursor at its
 * end: a field given a plain string starts before it, and a field focused from code then takes the next words in front of the old ones.
 */
@Composable
internal fun rememberDraftFieldValue(text: String, onChange: (String) -> Unit): DraftFieldValue {
    var typed by remember { mutableStateOf(text.withCursorAtEnd()) }
    val shown = if (typed.text == text) typed else text.withCursorAtEnd()
    SideEffect { typed = shown }
    return DraftFieldValue(shown) {
        val isEdited = it.text != typed.text
        typed = it
        if (isEdited) onChange(it.text)
    }
}

private fun String.withCursorAtEnd() = TextFieldValue(text = this, selection = TextRange(length))
