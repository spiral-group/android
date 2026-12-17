/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import org.junit.Rule
import org.junit.Test

class PostShapeTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `its size, from the SDK's ratio`() {
        // The ratio is `spiral_post_display_aspect`'s, already clamped to 0.5…4 (W9 `aspect` vectors)
        val expected = mapOf(
            1.0 to (340 to 340),
            4.0 / 3 to (340 to 255),
            4.0 to (340 to 85),
            // Only a tall one is kept low.
            0.75 to (225 to 300),
            0.5625 to (169 to 300),
            0.5 to (150 to 300),
        )
        for ((ratio, size) in expected) {
            val actual = PostShape.size(ratio, maxWidth = 340, PostShape.MAX_TALL_HEIGHT_DP)
            expect.withMessage("$ratio").that(actual.width to actual.height).isEqualTo(size)
        }
        expect.that(PostShape.size(0.75, maxWidth = 120, PostShape.MAX_TALL_HEIGHT_DP)).isEqualTo(PostShape.Size(120, 160))
    }
}
