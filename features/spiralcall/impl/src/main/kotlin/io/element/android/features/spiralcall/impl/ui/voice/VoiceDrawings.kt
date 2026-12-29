/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralcall.core.AURA_REACH
import io.element.android.features.spiralcall.core.AuraLayer
import io.element.android.features.spiralcall.core.OutlinePoint
import io.element.android.features.spiralcall.core.RIBBON_FADE
import io.element.android.features.spiralcall.core.RibbonLine
import io.element.android.features.spiralcall.core.TILE_EDGE_INSET
import io.element.android.features.spiralcall.core.VoiceFrame
import io.element.android.features.spiralcall.core.auraEdgeOffset
import io.element.android.features.spiralcall.core.auraEdgeStrength
import io.element.android.features.spiralcall.core.auraReach
import io.element.android.features.spiralcall.core.ribbonGapHalf
import io.element.android.features.spiralcall.core.tileOutline
import io.element.android.features.spiralcall.impl.ui.callVoiceColor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * iPhone's three drawings of a voice (question 383), one motion and one set of numbers: a face's Aura, a picture's edge, the bar's Ribbon.
 * Each draws in its place and round it, takes no room of its own, and says nothing to a screen reader. In the core's numbers, which are dp.
 */

/**
 * The Aura: a living edge round a face, bent by [userId]'s voice, a fainter stroke after it; in silence a still, faint circle.
 *
 * Its place is the face's own, under it (`Modifier.matchParentSize()` in a Box the avatar fills): the ring follows whatever size the avatar
 * really has, at any text size. It is drawn up to [auraReach] outside that place, where nothing may clip it.
 */
@Composable
internal fun CallAura(
    userId: String,
    modifier: Modifier = Modifier,
    /** How much further than on the stage it reaches. */
    magnitude: Float = 1f,
    /** How much of the circle stays in silence: all of it on the stage, none round the pill's face. */
    restingVisibility: Float = 1f,
    color: Color = ElementTheme.colors.iconAccentPrimary,
) {
    val path = remember { Path() }
    Spacer(
        modifier.voiceDrawing(LocalCallVoices.current, userId, AuraPace) { picture ->
            val face = size.minDimension.toDp().value.toDouble()
            if (face > 0) drawAura(picture, path, face / 2, auraReach(face, magnitude.toDouble()) / AURA_REACH, restingVisibility, color)
        }
    )
}

/** [face] over the Aura of [userId]; the face alone while there is nobody to hear. The face's size and place are its own either way. */
@Composable
internal fun FaceInAura(
    userId: String?,
    modifier: Modifier = Modifier,
    magnitude: Float = 1f,
    restingVisibility: Float = 1f,
    face: @Composable () -> Unit,
) {
    Box(modifier) {
        if (userId != null) CallAura(userId, Modifier.matchParentSize(), magnitude, restingVisibility, callVoiceColor())
        face()
    }
}

private fun DrawScope.drawAura(picture: VoicePicture, path: Path, faceRadius: Double, scale: Double, restingVisibility: Float, color: Color) {
    val energy = picture.frame.energy.toFloat()
    if (picture.isStill) {
        // No shape and no travel: the circle only brightens while the voice is on
        drawCircle(
            color = color,
            alpha = 0.25f * restingVisibility + 0.6f * energy,
            radius = (faceRadius + 6 * scale).toFloat().dp.toPx(),
            style = Stroke(2.5.dp.toPx()),
        )
        return
    }
    // A small face's ring is finer
    val line = scale.coerceIn(0.75, 1.0).toFloat()
    for (index in (if (picture.isSaving) 0 else 1) downTo 0) {
        val isEcho = index > 0
        // Nothing of the echo is to be seen at rest
        if (isEcho && energy <= 0f) continue
        val layer = AuraLayer(index, picture.frame, faceRadius, scale, isFlat = picture.isSaving)
        path.trace(AURA_STEPS) { step ->
            val angle = step.toDouble() / AURA_STEPS * 2 * PI
            val radius = layer.radius(angle).toFloat().dp.toPx()
            Offset(center.x + radius * cos(angle).toFloat(), center.y + radius * sin(angle).toFloat())
        }
        if (isEcho) {
            drawPath(path, color, alpha = 0.35f * energy, style = Stroke(4.dp.toPx() * line))
        } else {
            drawPath(path, color, alpha = 0.14f * energy)
            drawPath(path, color, alpha = 0.3f * restingVisibility + 0.6f * energy, style = Stroke((2 + energy).dp.toPx() * line))
        }
    }
}

/**
 * The edge of a picture in a group, a tile with [corner]s that fills its place, bent by [userId]'s voice as the Aura is. Nothing in silence.
 * It runs over the tile's own edge and up to 6 dp outside it, so it belongs over the picture, outside what clips that.
 */
@Composable
internal fun CallTileEdge(userId: String, corner: Dp, modifier: Modifier = Modifier, color: Color = ElementTheme.colors.iconAccentPrimary) {
    val path = remember { Path() }
    val outline = remember(corner) { TileOutline(corner.value.toDouble()) }
    Spacer(
        modifier.voiceDrawing(LocalCallVoices.current, userId, EdgePace) { picture -> drawTileEdge(picture, path, outline, corner, color) }
    )
}

private fun DrawScope.drawTileEdge(picture: VoicePicture, path: Path, outline: TileOutline, corner: Dp, color: Color) {
    val energy = picture.frame.energy.toFloat()
    if (energy <= 0.01f) return
    val strength = auraEdgeStrength(picture.frame.energy).toFloat()
    if (picture.isStill) {
        val inset = 1.5.dp.toPx()
        drawRoundRect(
            color = color,
            alpha = strength,
            topLeft = Offset(inset, inset),
            size = Size(size.width - 2 * inset, size.height - 2 * inset),
            cornerRadius = CornerRadius((corner.toPx() - inset).coerceAtLeast(0f)),
            style = Stroke(2.5.dp.toPx()),
        )
        return
    }
    // Walked once a size: a frame only bends it
    val points = outline.of(size.width.toDp().value.toDouble(), size.height.toDp().value.toDouble())
    for (layer in (if (picture.isSaving) 0 else 1) downTo 0) {
        path.trace(EDGE_STEPS) { step ->
            val point = points[step]
            val offset = auraEdgeOffset(layer, picture.frame, phase = step.toDouble() / EDGE_STEPS * 2 * PI)
            Offset((point.x + point.outX * offset).toFloat().dp.toPx(), (point.y + point.outY * offset).toFloat().dp.toPx())
        }
        if (layer > 0) {
            drawPath(path, color, alpha = 0.3f * energy, style = Stroke(4.dp.toPx()))
        } else {
            drawPath(path, color, alpha = strength, style = Stroke((2 + energy).dp.toPx()))
        }
    }
}

private class TileOutline(private val corner: Double) {
    private var size: Pair<Double, Double>? = null
    private var points: List<OutlinePoint> = emptyList()

    fun of(width: Double, height: Double): List<OutlinePoint> {
        if (size != width to height) {
            points = tileOutline(width, height, (corner - 5).coerceAtLeast(0.0), TILE_EDGE_INSET, EDGE_STEPS)
            size = width to height
        }
        return points
    }
}

/**
 * The Ribbon across the green bar: three fine lines from the words to both ends, which swell and travel outwards with the loudest voice of
 * the call and rest, never gone, in silence. They keep out of the words, [wordsWidth] pixels wide in the bar's middle, so the white on the
 * green is as readable as without them. The same on both sides, so it has no direction to turn.
 */
@Composable
internal fun CallRibbon(wordsWidth: () -> Int, color: Color, modifier: Modifier = Modifier) {
    val path = remember { Path() }
    Spacer(
        modifier.voiceDrawing(LocalCallVoices.current, userId = null, RibbonPace) { picture -> drawRibbon(picture, path, wordsWidth(), color) }
    )
}

private fun DrawScope.drawRibbon(picture: VoicePicture, path: Path, wordsWidth: Int, color: Color) {
    // Still: one shape at a fixed swing, whose strength alone follows the voice
    val frame = if (picture.isStill) VoiceFrame(energy = 0.4, time = 0.0, travel = 0.0) else picture.frame
    val strength = if (picture.isStill) 0.45f + 0.55f * picture.frame.energy.toFloat() else 1f
    val width = size.width.toDp().value.toDouble()
    val gapHalf = ribbonGapHalf(width, wordsWidth.toDp().value.toDouble())
    val middle = size.height / 2
    for (side in SIDES) {
        val start = width / 2 + side * gapHalf
        val length = width / 2 - gapHalf
        val steps = (length / RIBBON_STEP).toInt().coerceAtLeast(1)
        val startX = start.toFloat().dp.toPx()
        val fade = Brush.horizontalGradient(
            0f to color.copy(alpha = 0f),
            1f to color,
            startX = startX,
            endX = (start + side * RIBBON_FADE).toFloat().dp.toPx(),
        )
        for ((index, look) in RIBBON_LINES.withIndex()) {
            if (picture.isSaving && index > 0) break
            val line = RibbonLine(index, frame, isFlat = picture.isStill || picture.isSaving)
            path.trace(steps, isClosed = false) { step ->
                val x = start + side * step * length / steps
                Offset(x.toFloat().dp.toPx(), middle + line.height(x, width, gapHalf).toFloat().dp.toPx())
            }
            drawPath(path, fade, alpha = look.alpha * strength, style = Stroke(look.width.toPx()))
        }
    }
}

/** Anew through the points of [steps] steps: one path serves all of a drawing's frames. */
private inline fun Path.trace(steps: Int, isClosed: Boolean = true, pointAt: (Int) -> Offset) {
    rewind()
    for (step in 0..steps) {
        val point = pointAt(step)
        if (step == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
    }
    if (isClosed) close()
}

private class RibbonLook(val alpha: Float, val width: Dp)

private val RIBBON_LINES = listOf(RibbonLook(0.9f, 1.8.dp), RibbonLook(0.5f, 1.3.dp), RibbonLook(0.3f, 1.dp))
private val AuraPace = VoicePace(speechSpeed = 1.6)
private val EdgePace = VoicePace(speechSpeed = 1.4)

/** The timeline under the bar has the frames first: half of them are enough for a band this low. */
private val RibbonPace = VoicePace(speechSpeed = 1.0, framesPerSecond = 30)
private val SIDES = intArrayOf(-1, 1)
private const val AURA_STEPS = 120
private const val EDGE_STEPS = 200
private const val RIBBON_STEP = 3.0
