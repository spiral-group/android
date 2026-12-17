/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test

class SenderHueTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the hues iOS gives`() {
        for (vector in vectors("sender_hues", count = 7)) {
            val (userId, hue) = vector.jsonArray.map { it.jsonPrimitive.content }
            expect.withMessage(userId).that(SenderHue.of(userId).name.lowercase()).isEqualTo(hue)
        }
    }
}
