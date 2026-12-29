/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.search

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The field of the search over the calls and Contacts. It lives with the session, through another tab, another app and a turned phone, and is
 * never saved: what somebody types may be a name or a number.
 */
@Stable
class CallsSearch {
    val input = TextFieldState()

    var isOpen by mutableStateOf(false)
        private set

    /** What is searched for: trimmed, as Rust gives it back; empty while nothing is. */
    val query: String get() = if (isOpen) input.text.toString().trim() else ""

    /** Just opened: the keyboard comes, and not again when the person returns from somebody they found. */
    private var needsFocus = false

    fun takeFocusRequest(): Boolean = needsFocus.also { needsFocus = false }

    fun open() {
        isOpen = true
        needsFocus = true
    }

    /** The field stays, and the keyboard with it. */
    fun clear() = input.clearText()

    fun close() {
        isOpen = false
        needsFocus = false
        input.clearText()
    }

    /** The text's own prints what was typed. */
    override fun toString(): String = "CallsSearch"
}
