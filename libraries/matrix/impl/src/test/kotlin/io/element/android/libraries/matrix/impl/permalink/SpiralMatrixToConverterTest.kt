/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.permalink

import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralMatrixToConverterTest : RobolectricTest() {
    private val converter = SpiralMatrixToConverter()

    @Test
    fun `a matrix to link is kept`() {
        val uri = "https://matrix.to/#/#room:matrix.org".toUri()
        assertThat(converter.convert(uri)).isEqualTo(uri)
    }

    @Test
    fun `nothing else is a permalink`() {
        for (url in listOf(
            "https://app.element.io/#/room/#room:matrix.org",
            "https://evil.example/#/user/@a:spiral.md",
            "https://evil.example/https://matrix.to/#/@a:spiral.md",
            "element://room/#room:matrix.org",
            "http://matrix.to/#/@a:spiral.md",
        )) {
            assertThat(converter.convert(url.toUri())).isNull()
        }
    }
}
