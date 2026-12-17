/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.text

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MatrixIdTextTest {
    @Test
    fun `an ID inside a sentence is isolated left to right and nothing else changes`() {
        assertThat("@alice:server.org".isolatedLtr()).isEqualTo("\u2066@alice:server.org\u2069")
        assertThat("#room:server.org".isolatedLtr()).isEqualTo("\u2066#room:server.org\u2069")
    }

    @Test
    fun `what a screen reader gets of a sentence is the sentence without the isolates`() {
        val sentence = "آلیس (${"@alice:server.org".isolatedLtr()}) شما را دعوت کرد"
        assertThat(sentence.withoutIsolates()).isEqualTo("آلیس (@alice:server.org) شما را دعوت کرد")
        assertThat("@alice:server.org".withoutIsolates()).isEqualTo("@alice:server.org")
    }

    @Test
    fun `isolates a person put in their own name stay`() {
        val name = "\u2066علی\u2069"
        assertThat("$name (${"@ali:server.org".isolatedLtr()})".withoutIsolates()).isEqualTo("$name (@ali:server.org)")
    }

    @Test
    fun `an ID line sits at the screen's start whichever way the ID runs`() {
        assertThat(matrixIdTextAlign(TextAlign.Unspecified, LayoutDirection.Rtl)).isEqualTo(TextAlign.Right)
        assertThat(matrixIdTextAlign(TextAlign.Start, LayoutDirection.Rtl)).isEqualTo(TextAlign.Right)
        assertThat(matrixIdTextAlign(TextAlign.Unspecified, LayoutDirection.Ltr)).isEqualTo(TextAlign.Left)
        assertThat(matrixIdTextAlign(TextAlign.Start, LayoutDirection.Ltr)).isEqualTo(TextAlign.Left)
    }

    @Test
    fun `an ID line asked for the end sits at the screen's end`() {
        assertThat(matrixIdTextAlign(TextAlign.End, LayoutDirection.Rtl)).isEqualTo(TextAlign.Left)
        assertThat(matrixIdTextAlign(TextAlign.End, LayoutDirection.Ltr)).isEqualTo(TextAlign.Right)
    }

    @Test
    fun `a centred or absolute alignment is kept`() {
        listOf(TextAlign.Center, TextAlign.Left, TextAlign.Right, TextAlign.Justify).forEach { align ->
            assertThat(matrixIdTextAlign(align, LayoutDirection.Rtl)).isEqualTo(align)
        }
    }
}
