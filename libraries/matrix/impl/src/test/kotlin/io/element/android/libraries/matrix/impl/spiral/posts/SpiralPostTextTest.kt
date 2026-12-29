/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

class SpiralPostTextTest {
    @Test
    fun `a lone high surrogate becomes U+FFFD`() {
        assertThat("a\ud800b".wellFormed()).isEqualTo("a�b")
    }

    @Test
    fun `a lone low surrogate becomes U+FFFD, at either end too`() {
        assertThat("\udc00x\udfff".wellFormed()).isEqualTo("�x�")
        assertThat("x\ud800".wellFormed()).isEqualTo("x�")
    }

    @Test
    fun `a pair stays, and a pair split the wrong way round is two lone halves`() {
        assertThat("😀".wellFormed()).isEqualTo("😀")
        assertThat("\ude00\ud83d".wellFormed()).isEqualTo("��")
        assertThat("\ud800😀".wellFormed()).isEqualTo("�😀")
    }

    @Test
    fun `text with no lone surrogate is the same instance`() {
        val text = """{"op":{"set":"\ud800 stays an escape"}} 😀"""
        assertThat(text.wellFormed()).isSameInstanceAs(text)
    }

    // Lone surrogates, which only an escaped string can hold
    @Suppress("StringShouldBeRawString")
    @Test
    fun `what comes out is what the bindings' encoder takes`() {
        // UniFFI lowers a string with REPORT on malformed input: the reason the text is made well formed first
        val encoder = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        listOf("\ud800", "{\"method\":\"\udc00\"}", "a\ud800\ud800b").forEach {
            encoder.reset()
            assertThat(encoder.encode(CharBuffer.wrap(it.wellFormed())).remaining()).isGreaterThan(0)
        }
    }
}
