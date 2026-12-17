/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection

/*
 * A Matrix ID (`@alice:server.org`, `#room:server.org`) is read left to right in every language. Compose lays a text out in the
 * screen's direction, so on an Arabic, Hebrew or Persian screen the leading «@» or «#», a neutral character, moves to the other end:
 * `alice:server.org@`. Two ways to keep it whole, both here.
 */

/**
 * For a text that shows only an ID: laid out left to right, and still aligned to the screen's start (the right edge in RTL). The
 * text itself is unchanged, so what TalkBack reads and what is copied is the ID as it is.
 */
@Composable
@ReadOnlyComposable
fun TextStyle.forMatrixId(): TextStyle = copy(
    textDirection = TextDirection.Ltr,
    textAlign = matrixIdTextAlign(textAlign, LocalLayoutDirection.current),
)

/**
 * For an ID inside a longer text (a sentence, «name (ID)»): isolated left to right with LRI…PDI, so the text around it keeps its
 * own direction. Use it only where [forMatrixId] can't be: the isolates are in the drawn string.
 */
fun String.isolatedLtr(): String = "$LEFT_TO_RIGHT_ISOLATE$this$POP_DIRECTIONAL_ISOLATE"

/**
 * [this] without the isolates [isolatedLtr] adds around an ID: what a screen reader or the clipboard should get. Only an LRI…PDI pair
 * around an ID-shaped run (a sigil, then no space and no other isolate) is taken out; isolates a person put in their name stay.
 * Its limits: a legacy alias with whitespace keeps its isolates, and an LRI…PDI a person typed around an ID-shaped run is taken out.
 */
fun String.withoutIsolates(): String = ISOLATED_ID.replace(this, "\$1")

/**
 * TalkBack reads a text that carries [isolatedLtr] IDs without the isolates. It replaces the text's own semantics, so put it only
 * on a plain text that nothing taps or selects.
 */
fun Modifier.readWithoutIsolates(text: String): Modifier = clearAndSetSemantics { this.text = AnnotatedString(text.withoutIsolates()) }

/**
 * Where an ID line laid out left to right sits: [TextAlign.Start] and [TextAlign.End] follow the paragraph's direction, which is
 * now left to right, so they become the screen's own edges.
 */
fun matrixIdTextAlign(requested: TextAlign, layoutDirection: LayoutDirection): TextAlign {
    val isRtl = layoutDirection == LayoutDirection.Rtl
    return when (requested) {
        TextAlign.Unspecified, TextAlign.Start -> if (isRtl) TextAlign.Right else TextAlign.Left
        TextAlign.End -> if (isRtl) TextAlign.Left else TextAlign.Right
        else -> requested
    }
}

private const val LEFT_TO_RIGHT_ISOLATE = '\u2066'
private const val POP_DIRECTIONAL_ISOLATE = '\u2069'
private val ISOLATED_ID = Regex("\u2066([@#!][^\\s\u2066\u2069]*)\u2069")
