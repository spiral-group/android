/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.json

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class JsonDepthTest {
    @Test
    fun `nesting is counted over objects and arrays`() {
        assertThat(isJsonNestedTooDeep("[".repeat(64) + "]".repeat(64))).isFalse()
        assertThat(isJsonNestedTooDeep("[".repeat(65) + "]".repeat(65))).isTrue()
        assertThat(isJsonNestedTooDeep("""{"a":[""".repeat(33))).isTrue()
        assertThat(isJsonNestedTooDeep("[],".repeat(1_000))).isFalse()
    }

    // Escaped quotes and backslashes, the point of the test, read best escaped
    @Suppress("StringShouldBeRawString")
    @Test
    fun `brackets in strings don't nest`() {
        assertThat(isJsonNestedTooDeep("[\"" + "[".repeat(1_000) + "\"]")).isFalse()
        assertThat(isJsonNestedTooDeep("[\"\\\"" + "[".repeat(1_000) + "\"]")).isFalse()
        assertThat(isJsonNestedTooDeep("[\"\\\\\"" + "[".repeat(64))).isTrue()
    }
}
