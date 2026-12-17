/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SasNamesTest {
    @Test
    fun `the 64 names have their places, in any case`() {
        assertThat(sasEmojiIndex("Dog")).isEqualTo(0)
        assertThat(sasEmojiIndex("THUMBS UP")).isEqualTo(36)
        assertThat(sasEmojiIndex("light bulb")).isEqualTo(41)
        assertThat(sasEmojiIndex(" Pin ")).isEqualTo(63)
        assertThat(sasEmojiIndex("Wrench")).isNull()
    }
}
