/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.media

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.number
import io.element.android.libraries.spiralrules.rows
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test

class GalleryMosaicTest {
    @get:Rule val expect: Expect = Expect.create()

    /** W10 § 9.1. */
    @Test
    fun `the mosaics of albums`() {
        val cases = vectors("gallery_mosaic.json").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(9)
        for (case in cases) {
            val ratios = case.getValue("ratios").jsonArray.map { it.jsonPrimitive.doubleOrNull }
            val mosaic = GalleryMosaic.of(ratios, width = 330.0)
            val name = case["name"].text!!
            expect.withMessage(name).that(GalleryMosaic.overflowCount(ratios.size)).isEqualTo(case["overflow"].number)
            expect.withMessage(name).that(mosaic.rowCounts).isEqualTo(case.getValue("rows").jsonArray.map { it.number })
            expect.withMessage(name).that(mosaic.frames.map { listOf(it.x, it.y, it.width, it.height).map(Double::toInt) })
                .isEqualTo(case.getValue("frames").rows.map { frame -> frame.map { it.number } })
            expect.withMessage(name).that(listOf(mosaic.width, mosaic.height).map(Double::toInt))
                .isEqualTo(case.getValue("size").jsonArray.map { it.number })
        }
    }

    /** The row expectations of iOS's `GalleryMosaicTests`, run on iOS there. */
    @Test
    fun `the rows iOS expects`() {
        val landscape = 3 / 2.0
        val wide = 16 / 9.0
        val portrait = 3 / 4.0
        val square = 1.0
        val expected = mapOf(
            listOf(wide, wide) to listOf(1, 1),
            listOf(portrait, portrait) to listOf(2),
            listOf(square, square) to listOf(2),
            listOf(landscape, portrait) to listOf(2),
            List(3) { landscape } to listOf(1, 2),
            List(3) { portrait } to listOf(3),
            listOf(portrait, portrait, landscape) to listOf(2, 1),
            List(4) { landscape } to listOf(1, 3),
            List(4) { square } to listOf(2, 2),
            listOf(portrait, landscape, square, portrait, wide) to listOf(2, 3),
            List(6) { landscape } to listOf(2, 3),
        )
        for ((ratios, rows) in expected) {
            expect.withMessage("$ratios").that(GalleryMosaic.of(ratios, width = 330.0).rowCounts).isEqualTo(rows)
        }
    }

    @Test
    fun `nothing to show has no size`() {
        assertThat(GalleryMosaic.of(emptyList(), width = 330.0).frames).isEmpty()
        for (width in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertThat(GalleryMosaic.of(listOf(1.0), width).frames).isEmpty()
            assertThat(GalleryMosaic.of(listOf(1.0), width = 330.0, spacing = width).frames.size).isEqualTo(if (width == 0.0) 1 else 0)
        }
    }

    @Test
    fun `a sliver of an album has no negative sizes`() {
        for (width in listOf(0.001, 0.5, 1.0, 3.0, 5.0)) {
            for (count in 1..5) {
                val mosaic = GalleryMosaic.of(List(count) { 1.0 }, width)
                assertThat(mosaic.height).isAtLeast(0.0)
                for (frame in mosaic.frames) {
                    assertThat(listOf(frame.x, frame.y, frame.width, frame.height).min()).isAtLeast(0.0)
                }
            }
        }
    }

    @Test
    fun `every album fills the width and never overlaps`() {
        val shapes = listOf(null, 0.0, -1.0, 0.1, 0.75, 1.0, 1.5, 9.0, Double.NaN, Double.POSITIVE_INFINITY)
        for (count in 1..7) {
            for (start in shapes.indices) {
                val ratios = List(count) { shapes[(start + it * 3) % shapes.size] }
                val mosaic = GalleryMosaic.of(ratios, width = 330.0)
                assertThat(mosaic.frames).hasSize(minOf(count, 5))
                for (row in mosaic.frames.groupBy { it.y }.values) {
                    assertThat(row.first().x).isEqualTo(0.0)
                    assertThat(row.last().run { x + width }).isEqualTo(330.0)
                    row.zipWithNext { left, right -> assertThat(right.x - left.x - left.width).isEqualTo(GalleryMosaic.SPACING) }
                    assertThat(row.all { it.width > 0 && it.height > 0 }).isTrue()
                }
            }
        }
    }
}
