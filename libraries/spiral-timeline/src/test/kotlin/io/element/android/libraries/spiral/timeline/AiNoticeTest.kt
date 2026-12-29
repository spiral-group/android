/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiNoticeTest {
    @Test
    fun `only the field that is exactly true asks for the line`() {
        assertThat(AiNotice.isAsked(json("true"))).isTrue()
        listOf("false", "\"true\"", "1", "null", "{}", "[true]").forEach { value ->
            assertThat(AiNotice.isAsked(json(value))).isFalse()
        }
    }

    @Test
    fun `nothing asks for it without the field, outside the content or in no JSON`() {
        assertThat(AiNotice.isAsked("""{"type":"m.room.message","content":{"msgtype":"m.text","body":"Hi"}}""")).isFalse()
        assertThat(AiNotice.isAsked("""{"com.spiral.ai_notice":true,"content":{"body":"Hi"}}""")).isFalse()
        assertThat(AiNotice.isAsked("{")).isFalse()
        assertThat(AiNotice.isAsked(null)).isFalse()
    }

    private fun json(value: String) = """{"type":"m.room.message","content":{"msgtype":"m.text","body":"Hi","com.spiral.ai_notice":$value}}"""
}
