/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.media.GalleryMosaic
import kotlinx.serialization.json.jsonArray
import org.junit.Rule
import org.junit.Test

/** W3's vectors against the mosaic the feed has too. */
class GalleryMosaicVectorsTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the albums of W3`() {
        for (vector in objectVectors("gallery_mosaic", count = 15)) {
            val name = vector.textOrNull("name")
            val mosaic = GalleryMosaic.of(vector.getValue("ratios").jsonArray.numbers(), width = 330.0)
            expect.withMessage(name).that(mosaic.frames.map { listOf(it.x, it.y, it.width, it.height) })
                .isEqualTo(vector.getValue("frames").jsonArray.map { it.jsonArray.numbers() })
            expect.withMessage(name).that(mosaic.height.toLong()).isEqualTo(vector.longOrNull("height"))
            expect.withMessage(name).that(mosaic.rowCounts.map { it.toDouble() }).isEqualTo(vector.getValue("rows").jsonArray.numbers())
        }
    }

    @Test
    fun `what the last tile counts`() {
        val expected = mapOf(0 to 0, 1 to 0, 5 to 0, 6 to 2, 10 to 6)
        assertThat(expected.mapValues { GalleryMosaic.overflowCount(it.key) }).isEqualTo(expected)
    }

    @Test
    fun `nothing to show`() {
        val mosaic = GalleryMosaic.of(emptyList(), width = 330.0)
        assertThat(mosaic.frames).isEmpty()
        assertThat(mosaic.width to mosaic.height).isEqualTo(0.0 to 0.0)
    }
}
