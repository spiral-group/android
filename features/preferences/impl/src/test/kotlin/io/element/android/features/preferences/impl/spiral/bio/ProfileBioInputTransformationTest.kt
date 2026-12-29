/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.profile.FeedBio
import org.junit.Test

/** The limit at input; what is kept is `FeedBio.limited`'s, here is where the caret goes. */
class ProfileBioInputTransformationTest {
    /** [text] typed or pasted at [at], as the field does it: the caret ends after what was put in. */
    private fun TextFieldState.put(text: String, at: Int, until: Int = at) = edit {
        replace(at, until, text)
        selection = TextRange(at + text.length)
        with(ProfileBioInputTransformation) { transformInput() }
    }

    @Test
    fun `typing at the limit adds nothing and leaves the caret where it was`() {
        val full = "a".repeat(FeedBio.MAX_LENGTH)
        val state = TextFieldState(full, TextRange(3))
        state.put("a", at = 3)
        assertThat(state.text.toString()).isEqualTo(full)
        assertThat(state.selection).isEqualTo(TextRange(3))
    }

    @Test
    fun `a paste in the middle keeps what fits and what follows it, the caret after it`() {
        val state = TextFieldState("a".repeat(100) + "z".repeat(50))
        state.put("m".repeat(30), at = 100)
        assertThat(state.text.toString()).isEqualTo("a".repeat(100) + "m".repeat(10) + "z".repeat(50))
        assertThat(state.selection).isEqualTo(TextRange(110))
    }

    @Test
    fun `an emoji is kept whole or not at all`() {
        val coder = "\uD83D\uDC69\u200D\uD83D\uDCBB"
        val almostFull = "a".repeat(FeedBio.MAX_LENGTH - 1)
        val state = TextFieldState(almostFull)
        state.put(coder + coder, at = almostFull.length)
        assertThat(state.text.toString()).isEqualTo(almostFull + coder)
    }

    @Test
    fun `an edit of a stored longer bio cuts it to the limit, one that changes nothing doesn't`() {
        val long = "a".repeat(FeedBio.MAX_LENGTH + 5)
        val state = TextFieldState(long)
        state.put("a", at = 0, until = 1)
        assertThat(state.text.toString()).isEqualTo(long)
        state.put("", at = 4, until = 5)
        assertThat(state.text.toString()).isEqualTo("a".repeat(FeedBio.MAX_LENGTH))
    }

    @Test
    fun `what fits is left as typed`() {
        val state = TextFieldState("Hi ")
        state.put(" there \n", at = 3)
        assertThat(state.text.toString()).isEqualTo("Hi  there \n")
    }
}
