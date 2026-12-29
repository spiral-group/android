/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import android.app.UiModeManager
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.BubbleInkColors
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.LocalBubbleInkColors
import io.element.android.compound.theme.bubbleInkColors
import io.element.android.compound.theme.spiralColors
import io.element.android.features.spiralpost.api.LocalSpiralPostListPlace
import io.element.android.features.spiralpost.api.MutableSpiralPostListPlace
import io.element.android.libraries.designsystem.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Whether the room's background picture is drawn under the timeline, so that what sits straight on it (a date, a state line) takes a
 * surface of its own, and everything on it the one shadow (question 359, W3 § 6.1).
 */
val LocalChatBackgroundDrawn = staticCompositionLocalOf { false }

/** The shadows of what lies on the picture, one prepared texture per corner; null where the picture isn't drawn. */
internal val LocalChatShadows = staticCompositionLocalOf<ChatShadows?> { null }

/**
 * The room's background, "Mist": the brand's hills, covering the list without stretching and cropped from the sides and the top, as
 * the hills are at the bottom (iOS `SpiralChatBackground`). With high-contrast text it is the plain canvas, as iOS falls back with Reduce
 * Transparency and Increase Contrast. The picture stands still in a layer of its own, so a scroll doesn't draw it again.
 *
 * Also provides the bubbles' inks, made once for the timeline rather than once per bubble.
 */
@Composable
fun SpiralChatBackground(
    modifier: Modifier = Modifier,
    isPictureDrawn: Boolean = rememberIsChatPictureDrawn(),
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = ElementTheme.colors
    val ownBubble = ElementTheme.spiralColors.ownBubble
    val inks: BubbleInkColors = remember(colors, ownBubble) { bubbleInkColors(colors, ownBubble) }
    val shadowColor = ElementTheme.spiralColors.chatShadow
    val density = LocalDensity.current.density
    val shadows = remember(isPictureDrawn, shadowColor, density) { if (isPictureDrawn) ChatShadows(shadowColor, density) else null }
    // The list fills this box: its place in the window is what a post's field measures the keyboard's room against
    val listPlace = remember { MutableSpiralPostListPlace() }
    Box(
        modifier = modifier
            .background(ElementTheme.colors.bgCanvasDefault)
            .onGloballyPositioned {
                val bounds = it.boundsInWindow()
                listPlace.top = bounds.top.roundToInt()
                listPlace.bottom = bounds.bottom.roundToInt()
            },
    ) {
        if (isPictureDrawn) {
            Image(
                painter = painterResource(if (ElementTheme.isLightTheme) R.drawable.spiral_chat_background_light else R.drawable.spiral_chat_background_dark),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // The hills are at the bottom; the picture isn't mirrored right to left
                alignment = Alignment.BottomCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(),
            )
        }
        CompositionLocalProvider(
            LocalChatBackgroundDrawn provides isPictureDrawn,
            LocalChatShadows provides shadows,
            LocalBubbleInkColors provides inks,
            LocalSpiralPostListPlace provides listPlace,
        ) {
            content()
        }
    }
}

/** The picture is drawn unless the person asks for more contrast (API 34+), followed while the screen is shown; previews draw it. */
@Composable
fun rememberIsChatPictureDrawn(): Boolean {
    if (LocalInspectionMode.current) return true
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
    val context = LocalContext.current
    val uiModeManager = remember(context) { context.getSystemService(UiModeManager::class.java) } ?: return true
    var contrast by remember(uiModeManager) { mutableFloatStateOf(uiModeManager.contrast) }
    DisposableEffect(uiModeManager) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        uiModeManager.addContrastChangeListener(context.mainExecutor, listener)
        onDispose { uiModeManager.removeContrastChangeListener(listener) }
    }
    return contrast <= 0f
}

/**
 * A line that sits straight on the canvas, such as a date or a state, takes a capsule of the chat surface where the picture is drawn
 * (iOS `chatBackgroundChip`). Inside a parent that clips, the shadow would be cut: [isElevated] false leaves it out.
 */
@Composable
fun Modifier.chatBackgroundChip(isElevated: Boolean = true): Modifier {
    if (!LocalChatBackgroundDrawn.current) return this
    val surface = ElementTheme.spiralColors.chatBackgroundSurface
    return this
        .then(if (isElevated) Modifier.chatElevation(corner = null, isCovered = surface.alpha == 1f) else Modifier)
        .background(surface, CircleShape)
        .padding(horizontal = 10.dp, vertical = 3.dp)
}

/**
 * The one soft shadow of what lies on the picture (blur 12, 3 down, 20 %; question 359), under a rounded rectangle of the view's own size,
 * or a capsule when [corner] is null. Drawn from one prepared texture in slices, never a `Modifier.shadow` per row; none on the plain
 * canvas. [isCovered] says the view fills that shape with a solid colour over it, so the shadow is drawn only round it.
 */
@Composable
fun Modifier.chatElevation(corner: Dp?, isCovered: Boolean): Modifier {
    val shadows = LocalChatShadows.current ?: return this
    return drawBehind {
        val radius = corner?.toPx() ?: size.minDimension / 2
        shadows.draw(this, Radii(radius, radius, radius, radius), isCovered)
    }
}

/** The same under a shape whose corners differ, as a bubble's small one at its sender's side; mirrored right to left with the shape. */
@Composable
fun Modifier.chatElevation(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp, isCovered: Boolean): Modifier {
    val shadows = LocalChatShadows.current ?: return this
    return drawBehind {
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val (left, right) = if (isLtr) topStart to topEnd else topEnd to topStart
        val (bottomLeft, bottomRight) = if (isLtr) bottomStart to bottomEnd else bottomEnd to bottomStart
        shadows.draw(this, Radii(left.toPx(), right.toPx(), bottomRight.toPx(), bottomLeft.toPx()), isCovered)
    }
}

/** Corners in pixels, clockwise from the top left. */
internal data class Radii(val topLeft: Float, val topRight: Float, val bottomRight: Float, val bottomLeft: Float)

/** The shadow textures, one per set of corners in pixels, made on first use and kept for the screen. */
@Immutable
internal class ChatShadows(private val color: Color, private val density: Float) {
    private val textures = HashMap<List<Int>, ShadowTexture>()
    private val blur = BLUR * density
    private val offsetY = (OFFSET_Y * density).roundToInt()

    fun draw(scope: DrawScope, radii: Radii, isCovered: Boolean) = with(scope) {
        val most = size.minDimension / 2
        val corners = listOf(radii.topLeft, radii.topRight, radii.bottomRight, radii.bottomLeft).map { it.coerceAtMost(most).roundToInt().coerceAtLeast(1) }
        val texture = textures.getOrPut(corners) { ShadowTexture.make(corners, blur, color) }
        texture.draw(this, offsetY, isCovered)
    }

    private companion object {
        const val BLUR = 12f
        const val OFFSET_Y = 3f
    }
}

/**
 * A blurred rounded square, [pad] pixels of blur round it and [cap] pixels to each corner (the largest radius, so every corner fits in its
 * patch), laid round a view by [shadowSlices].
 */
private class ShadowTexture(private val image: ImageBitmap, private val pad: Int, private val cap: Int) {
    fun draw(scope: DrawScope, offsetY: Int, isCovered: Boolean) = with(scope) {
        shadowSlices(size.width.roundToInt(), size.height.roundToInt(), pad, cap, offsetY, isCovered).forEach { slice ->
            drawImage(
                image = image,
                srcOffset = IntOffset(slice.srcX, slice.srcY),
                srcSize = IntSize(slice.srcWidth, slice.srcHeight),
                dstOffset = IntOffset(slice.dstX, slice.dstY),
                dstSize = IntSize(slice.dstWidth, slice.dstHeight),
            )
        }
    }

    companion object {
        private const val ALPHA = 0.2f

        /** [corners] clockwise from the top left. */
        fun make(corners: List<Int>, blur: Float, color: Color): ShadowTexture {
            val radius = corners.max()
            val pad = ceil(blur * 2).toInt()
            val side = 2 * (pad + radius) + 1
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.copy(alpha = ALPHA).toArgb()
                maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            }
            val rect = RectF(pad.toFloat(), pad.toFloat(), (side - pad).toFloat(), (side - pad).toFloat())
            val radii = corners.flatMap { listOf(it.toFloat(), it.toFloat()) }.toFloatArray()
            Canvas(bitmap).drawPath(Path().apply { addRoundRect(rect, radii, Path.Direction.CW) }, paint)
            return ShadowTexture(bitmap.asImageBitmap(), pad, radius)
        }
    }
}
