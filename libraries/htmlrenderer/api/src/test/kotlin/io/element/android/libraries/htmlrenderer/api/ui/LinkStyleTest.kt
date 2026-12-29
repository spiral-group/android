/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.htmlrenderer.api.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withAnnotation
import androidx.compose.ui.text.withStyle
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.htmlrenderer.api.HtmlMessageParser
import org.junit.Test

class LinkStyleTest {
    private val text = buildAnnotatedString {
        append("the map is ")
        withAnnotation(HtmlMessageParser.LINK_ANNOTATION_TAG, "https://example.org/map") { append("here") }
    }

    @Test
    fun `a link in the colour of its text is underlined`() {
        val styled = text.applyLinkStyles(linkStyle(linkColor = Color.White, textColor = Color.White))
        val span = styled.spanStyles.single()
        assertThat(styled.text.substring(span.start, span.end)).isEqualTo("here")
        assertThat(span.item.textDecoration).isEqualTo(TextDecoration.Underline)
        assertThat(span.item.color).isEqualTo(Color.White)
    }

    @Test
    fun `a link with a colour of its own has no underline`() {
        val span = text.applyLinkStyles(linkStyle(linkColor = Color.Blue, textColor = Color.Black)).spanStyles.single()
        assertThat(span.item.textDecoration).isNull()
        assertThat(span.item.color).isEqualTo(Color.Blue)
    }

    @Test
    fun `a struck link keeps its strike under the underline, and only where both are`() {
        val struck = buildAnnotatedString {
            append("the map is ")
            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                append("not ")
                withAnnotation(HtmlMessageParser.LINK_ANNOTATION_TAG, "https://example.org/map") { append("here") }
            }
        }
        val styled = struck.applyLinkStyles(linkStyle(linkColor = Color.White, textColor = Color.White)).keepBothLines()
        val last = styled.spanStyles.last()
        assertThat(styled.text.substring(last.start, last.end)).isEqualTo("here")
        assertThat(last.item.textDecoration).isEqualTo(TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough)))
    }

    @Test
    fun `text with one of the two lines is left as it is`() {
        val struck = buildAnnotatedString {
            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append("struck") }
            withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append("underlined") }
        }
        assertThat(struck.keepBothLines().spanStyles).isEqualTo(struck.spanStyles)
    }
}
