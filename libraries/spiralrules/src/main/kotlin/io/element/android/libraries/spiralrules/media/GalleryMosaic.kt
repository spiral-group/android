/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.media

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * How an album's pictures share the width of a single photo: rows of one to three tiles, in their pictures' proportions as far as the
 * album's height allows.
 */
data class GalleryMosaic(
    /** Each visible tile's place, in order. */
    val frames: List<Frame>,
    /** The tiles in each row, from the top. */
    val rowCounts: List<Int>,
    val width: Double,
    val height: Double,
) {
    data class Frame(val x: Double, val y: Double, val width: Double, val height: Double)

    companion object {
        const val MAX_VISIBLE_TILES = 5
        const val SPACING = 2.0

        private val empty = GalleryMosaic(emptyList(), emptyList(), width = 0.0, height = 0.0)

        /** What the last tile shows over its picture: it and the pictures without a tile. 0 when every picture has one. */
        fun overflowCount(itemCount: Int): Int = if (itemCount > MAX_VISIBLE_TILES) itemCount - MAX_VISIBLE_TILES + 1 else 0

        /**
         * @param aspectRatios each picture's width over its height, null when unknown.
         * @param width the album's width. The result is in its unit.
         * @param spacing the gap between two tiles.
         */
        fun of(aspectRatios: List<Double?>, width: Double, spacing: Double = SPACING): GalleryMosaic {
            val ratios = aspectRatios.take(MAX_VISIBLE_TILES).map(::clampedRatio)
            val isDrawable = width.isFinite() && width > 0 && spacing.isFinite() && spacing >= 0
            if (ratios.isEmpty() || !isDrawable) return empty
            // The first of equal costs wins, so the order of the splits settles a tie.
            val best = rowSplits(ratios.size)
                .map { Candidate(it, ratios, spacing / width) }
                .minBy { it.cost }
            val frames = best.frames(width, spacing)
            return GalleryMosaic(frames, best.rowCounts, width, ceil(frames.maxOf { it.y + it.height }))
        }

        /** Between a 3:4 portrait and a 7:4 landscape, so that no tile in a row of three is a sliver. */
        private fun clampedRatio(ratio: Double?) = ratio?.takeIf { it.isFinite() && it > 0 }?.coerceIn(0.75, 1.75) ?: 1.0

        private fun rowSplits(tileCount: Int): List<List<Int>> {
            fun splits(remaining: Int, rows: Int): List<List<Int>> = when {
                remaining == 0 && rows == 0 -> listOf(emptyList())
                remaining == 0 || rows == 0 -> emptyList()
                else -> (1..minOf(3, remaining)).flatMap { first -> splits(remaining - first, rows - 1).map { listOf(first) + it } }
            }
            return (1..3).flatMap { splits(tileCount, it) }
        }
    }

    /** One way of splitting the tiles into rows, measured with the album's width as 1. */
    private class Candidate(val rowCounts: List<Int>, ratios: List<Double>, spacing: Double) {
        private val rowRatios: List<List<Double>>
        private val rowHeights: List<Double>
        val cost: Double

        init {
            val starts = rowCounts.runningFold(0, Int::plus)
            rowRatios = rowCounts.mapIndexed { row, count -> ratios.subList(starts[row], starts[row] + count) }
            val natural = rowRatios.map { (1 - spacing * (it.size - 1)) / it.sum() }
            rowHeights = natural.mapIndexed { row, height -> height.coerceIn(heightRange(rowCounts[row], ratios.size)) }
            val cropping = natural.zip(rowHeights) { before, after -> abs(before - after) }.sum()
            val totalHeight = rowHeights.sum() + spacing * (rowCounts.size - 1)
            val isTopHeavy = rowCounts.zipWithNext().any { (above, below) -> above > below }
            cost = abs(totalHeight - TARGET_HEIGHT) + cropping +
                EXTRA_ROW_COST * max(0, rowCounts.size - 2) +
                if (isTopHeavy) TOP_HEAVY_COST else 0.0
        }

        fun frames(width: Double, spacing: Double): List<Frame> {
            val frames = mutableListOf<Frame>()
            var y = 0.0
            for ((ratios, relativeHeight) in rowRatios.zip(rowHeights)) {
                val height = (relativeHeight * width).rounded()
                val available = width - spacing * (ratios.size - 1)
                var x = 0.0
                ratios.forEachIndexed { index, ratio ->
                    // The last tile takes what is left, so that rounding leaves no gap at the row's end.
                    val tileWidth = if (index == ratios.lastIndex) width - x else (available * ratio / ratios.sum()).rounded()
                    frames += Frame(x, y, tileWidth.coerceAtLeast(0.0), height)
                    x += tileWidth.coerceAtLeast(0.0) + spacing
                }
                y += height + spacing
            }
            return frames
        }

        private fun heightRange(tileCount: Int, albumTileCount: Int) = when {
            albumTileCount == 1 -> 0.5..1.0
            tileCount == 1 -> 0.5..0.75
            else -> 0.18..0.75
        }

        /** As Swift rounds; `kotlin.math.round` takes a half to the even side. */
        private fun Double.rounded() = floor(this + 0.5)

        private companion object {
            /** As tall as it is wide. */
            const val TARGET_HEIGHT = 1.0

            /** So that five landscapes go as two rows rather than three. */
            const val EXTRA_ROW_COST = 0.15

            /** The big pictures go on top. */
            const val TOP_HEAVY_COST = 0.25
        }
    }
}
