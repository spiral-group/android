/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.profile

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** `FeedBioTests.swift`, against the backend's `normalise_bio` tests; then the editor's cut. */
class FeedBioTest {
    @Test
    fun `a bio is one plain line`() {
        assertThat(FeedBio.normalised("  Hi,\n\nI am <b>Ann</b>\u0007 — https://x.y  ")).isEqualTo("Hi, I am <b>Ann</b> — https://x.y")
        assertThat(FeedBio.normalised(" \n\t ")).isEmpty()
    }

    @Test
    fun `a bio is compatibility normalised`() {
        assertThat(FeedBio.normalised("ﬁne Ａ")).isEqualTo("fine A")
    }

    @Test
    fun `a bio drops bidi overrides and zero width characters`() {
        assertThat(FeedBio.normalised("Ann ‮gpj.exe‬ ⁦x⁩​y﻿")).isEqualTo("Ann gpj.exe xy")
        assertThat(FeedBio.normalised("‮​")).isEmpty()
    }

    @Test
    fun `emoji sequences keep their joiner and tags, and count once`() {
        val coder = "👩‍💻"
        assertThat(FeedBio.normalised(coder)).isEqualTo(coder)
        assertThat(FeedBio.count(coder)).isEqualTo(1)
        val england = String(intArrayOf(0x1F3F4, 0xE0067, 0xE0062, 0xE0065, 0xE006E, 0xE0067, 0xE007F), 0, 7)
        assertThat(FeedBio.normalised(england)).isEqualTo(england)
        assertThat(FeedBio.count(england)).isEqualTo(1)
    }

    @Test
    fun `a newline counts as the one space it becomes`() {
        val text = "a".repeat(24) + "\n" + "b"
        assertThat(FeedBio.count(text)).isEqualTo(26)
        assertThat(FeedBio.count("a\n\n\nb")).isEqualTo(3)
    }

    @Test
    fun `typing at the limit adds nothing`() {
        val full = "a".repeat(FeedBio.MAX_LENGTH)
        assertThat(FeedBio.limited(full + "b", old = full)).isEqualTo(full)
        assertThat(FeedBio.limited("b$full", old = full)).isEqualTo(full)
    }

    @Test
    fun `a paste keeps what fits, wherever the caret was`() {
        val old = "a".repeat(80) + "z".repeat(70)
        val pasted = old.substring(0, 80) + "x".repeat(20) + old.substring(80)
        assertThat(FeedBio.limited(pasted, old = old)).isEqualTo("a".repeat(80) + "x".repeat(10) + "z".repeat(70))
    }

    @Test
    fun `a paste is cut between characters, not inside an emoji`() {
        val coder = "👩‍💻"
        val old = "a".repeat(159)
        assertThat(FeedBio.limited(old + coder + coder, old = old)).isEqualTo(old + coder)
    }

    @Test
    fun `a stored bio over the limit is cut from its end`() {
        val stored = "a".repeat(170)
        assertThat(FeedBio.limited(stored + "b", old = stored)).isEqualTo("a".repeat(FeedBio.MAX_LENGTH))
    }

    @Test
    fun `what fits is kept as typed, also with the spaces normalising drops`() {
        val typed = "  Hi  there \n"
        assertThat(FeedBio.limited(typed, old = "")).isEqualTo(typed)
        assertThat(FeedBio.fits("a".repeat(FeedBio.MAX_LENGTH) + "   ")).isTrue()
    }
}
