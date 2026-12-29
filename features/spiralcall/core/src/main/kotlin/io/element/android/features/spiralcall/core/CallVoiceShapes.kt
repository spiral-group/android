/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The shapes a voice bends, iPhone's formulas (`NativeCallAuraRing`, `NativeCallTileAuraEdge`, `NativeCallBarRibbon`). Lengths are in dp:
 * who draws them scales the picture, not the numbers.
 */

/** The room the Aura takes outside a 120 dp face on each side, at its loudest. */
const val AURA_REACH = 30.0
private const val AURA_FACE = 120.0

/** The same for a face of [diameter]: a small one's ring is in proportion. [magnitude] widens it, on the assistant's own page. */
fun auraReach(diameter: Double, magnitude: Double = 1.0): Double = AURA_REACH * magnitude * min(1.0, diameter / AURA_FACE)

/** One stroke of the Aura round a face: 0 the living edge, 1 the fainter one after it. Its numbers for one frame, then a radius per angle. */
class AuraLayer(private val layer: Int, frame: VoiceFrame, faceRadius: Double, scale: Double, isFlat: Boolean = false) {
    private val seed = layer * LAYER_SEED
    private val travel = frame.travel
    private val bend = frame.energy * (8 + 4 * flutter(frame, seed, isFlat)) * scale
    private val base = faceRadius + (7 + 5 * frame.energy + layer * 3 * frame.energy) * scale

    fun radius(angle: Double): Double {
        val shape = 0.55 * sin(3 * angle + travel * 1.3 + seed) +
            0.3 * sin(5 * angle - travel * 0.9 + seed * 0.5) +
            0.15 * sin(2 * angle + travel * 0.5)
        return base + bend * shape
    }
}

/** How far past a tile its edge comes at its loudest, and how far inside the tile the outline it bends is. */
const val TILE_EDGE_REACH = 6.0
const val TILE_EDGE_INSET = 5.5

/** How far outside a tile's outline its edge runs, at [phase] (0..2π) of the way round it. */
fun auraEdgeOffset(layer: Int, frame: VoiceFrame, phase: Double): Double {
    val seed = layer * LAYER_SEED
    val shape = 0.55 * sin(7 * phase + frame.travel * 1.3 + seed) + 0.3 * sin(11 * phase - frame.travel * 0.9 + seed)
    return 1 + frame.energy * (3 + 2 * shape) + layer * 2 * frame.energy
}

/**
 * How strong a tile's edge is, 0..1. Out of nothing and back into it: iPhone's formula alone starts and ends at 0.41, which pops. From
 * [EDGE_FADE] on, under any word said aloud, it is iPhone's number.
 */
fun auraEdgeStrength(energy: Double): Double = (0.4 + 0.55 * energy) * smoothstep(energy / EDGE_FADE)

private const val EDGE_FADE = 0.2

/** One line of the call bar's Ribbon, [line] 0 to 2: its numbers for one frame, then a height per place. The words' band stays free of it. */
class RibbonLine(line: Int, frame: VoiceFrame, isFlat: Boolean = false) {
    private val seed = line.toDouble()
    private val travel = frame.travel
    private val amplitude = (2 + 12 * frame.energy) * (1 + 0.25 * flutter(frame, seed, isFlat) * frame.energy) * (1 - 0.2 * seed)

    /** Over or under the bar's middle at [x] in a bar [width] wide, whose words and their margins take [gapHalf] on each side of its middle. */
    fun height(x: Double, width: Double, gapHalf: Double): Double {
        val distance = max(0.0, abs(x - width / 2) - gapHalf)
        val swell = 0.65 * sin(0.075 * distance - travel * 3 + seed * 1.9) + 0.35 * sin(0.16 * distance - travel * 4.4 + seed * 0.8)
        return amplitude * smoothstep(distance / RIBBON_FADE) * smoothstep(min(x, width - x) / RIBBON_END) * swell
    }
}

/** What [words] wide in a bar [width] wide keep free on each side of its middle; the lines keep a little of their own at the ends. */
fun ribbonGapHalf(width: Double, words: Double): Double = min(words / 2 + RIBBON_MARGIN, width / 2 - RIBBON_END)

/** How far from the words a line takes to reach its full swing and colour. */
const val RIBBON_FADE = 36.0
private const val RIBBON_MARGIN = 12.0
private const val RIBBON_END = 24.0
private const val LAYER_SEED = 2.1

private fun flutter(frame: VoiceFrame, seed: Double, isFlat: Boolean) = if (isFlat) 0.0 else voiceFlutter(frame.time, seed)

private fun smoothstep(value: Double): Double {
    val clamped = value.coerceIn(0.0, 1.0)
    return clamped * clamped * (3 - 2 * clamped)
}

/** A point of an outline, and which way is out of it there. */
data class OutlinePoint(val x: Double, val y: Double, val outX: Double, val outY: Double)

/** The outline of a [width] × [height] tile with [corner]s, [inset] inside it, walked clockwise from the top's left in [count] even steps. */
fun tileOutline(width: Double, height: Double, corner: Double, inset: Double, count: Int): List<OutlinePoint> {
    val outline = RoundedOutline(inset, inset, width - inset, height - inset, corner)
    return List(count + 1) { outline.at(it.toDouble() / count * outline.length) }
}

private class RoundedOutline(private val left: Double, private val top: Double, private val right: Double, private val bottom: Double, corner: Double) {
    private val radius = min(corner, min(right - left, bottom - top) / 2).coerceAtLeast(0.0)
    private val across = (right - left - 2 * radius).coerceAtLeast(0.0)
    private val down = (bottom - top - 2 * radius).coerceAtLeast(0.0)
    private val arc = PI / 2 * radius
    val length = 2 * across + 2 * down + 4 * arc

    fun at(distance: Double): OutlinePoint {
        var rest = distance % max(length, 0.001)
        if (rest <= across) return OutlinePoint(left + radius + rest, top, 0.0, -1.0)
        rest -= across
        if (rest <= arc) return corner(right - radius, top + radius, -PI / 2, rest)
        rest -= arc
        if (rest <= down) return OutlinePoint(right, top + radius + rest, 1.0, 0.0)
        rest -= down
        if (rest <= arc) return corner(right - radius, bottom - radius, 0.0, rest)
        rest -= arc
        if (rest <= across) return OutlinePoint(right - radius - rest, bottom, 0.0, 1.0)
        rest -= across
        if (rest <= arc) return corner(left + radius, bottom - radius, PI / 2, rest)
        rest -= arc
        if (rest <= down) return OutlinePoint(left, bottom - radius - rest, -1.0, 0.0)
        rest -= down
        return corner(left + radius, top + radius, PI, min(rest, arc))
    }

    private fun corner(x: Double, y: Double, start: Double, along: Double): OutlinePoint {
        val angle = start + if (radius > 0) along / radius else 0.0
        return OutlinePoint(x + radius * cos(angle), y + radius * sin(angle), cos(angle), sin(angle))
    }
}
