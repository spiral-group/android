/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import io.element.android.libraries.designsystem.components.avatar.AvatarData

/**
 * A field of [avatar]'s own colour, deep enough for white words in both themes (iOS `NativeCallBackdrop`, its `deep` tone): the monogram's,
 * an agent's own, or their photo blurred. Their colour stays until the photo is there, and when it can't be had.
 */
@Composable
fun AvatarField(avatar: AvatarData?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val agentId = avatar?.id?.takeIf { it.isAgentId() }
    val photo = remember(avatar?.url, avatar?.size) {
        avatar?.takeIf { it.url != null }?.let { ImageRequest.Builder(context).data(it).size(Size.ORIGINAL).transformations(FieldBlur).build() }
    }
    Box(modifier.clipToBounds().background(if (agentId == null) monogramFieldBrush() else agentBrush(agentId))) {
        if (photo != null) AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        val depth = if (photo == null && agentId == null) MONOGRAM_DEPTH else DEPTH
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = depth))) // raw: iOS's `deep` tone, no token
    }
}

/** As iOS: a photo comes no lighter than [FieldBlur] lets it, and white is at 6.2:1 over the light stop of a monogram, whose colours are known. */
private const val DEPTH = 0.55f
private const val MONOGRAM_DEPTH = 0.35f

/**
 * The photo's colours without its shapes, blurred once on a few pixels and kept in the cache: a live filter would run with every frame of a
 * voice, and Android before 12 has none.
 */
internal object FieldBlur : Transformation() {
    private const val SIDE = 32
    private const val RADIUS = 3
    private const val PASSES = 3

    /** Of 255, before [DEPTH]: on what is left of it the ring of a voice, the dark theme's accent, is at 3:1. */
    private const val LIGHTEST = 116f

    override val cacheKey = "spiral-field-blur-$SIDE-$RADIUS-$LIGHTEST"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val small = input.scale(SIDE, SIDE)
        val pixels = IntArray(SIDE * SIDE)
        small.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        val blurred = (0 until PASSES).fold(pixels) { last, _ -> blurredAcross(blurredAcross(last)) }
        return createBitmap(SIDE, SIDE).apply { setPixels(dimmed(blurred), 0, SIDE, 0, 0, SIDE, SIDE) }
    }

    /** A light photo as a whole darker, so that its lightest place is [LIGHTEST]; a darker one as it is. */
    private fun dimmed(pixels: IntArray): IntArray {
        val lightest = pixels.maxOf { 0.2126f * (it shr 16 and 0xFF) + 0.7152f * (it shr 8 and 0xFF) + 0.0722f * (it and 0xFF) }
        if (lightest <= LIGHTEST) return pixels
        val share = LIGHTEST / lightest
        fun Int.part(shift: Int) = ((this shr shift and 0xFF) * share).toInt() shl shift
        return IntArray(pixels.size) { 0xFF shl 24 or pixels[it].part(16) or pixels[it].part(8) or pixels[it].part(0) }
    }

    /** One pass along the rows, the result turned on its side: twice is along both, the right way round again. */
    private fun blurredAcross(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) {
                var red = 0
                var green = 0
                var blue = 0
                for (step in -RADIUS..RADIUS) {
                    val pixel = pixels[y * SIDE + (x + step).coerceIn(0, SIDE - 1)]
                    red += pixel shr 16 and 0xFF
                    green += pixel shr 8 and 0xFF
                    blue += pixel and 0xFF
                }
                val count = 2 * RADIUS + 1
                out[x * SIDE + y] = 0xFF shl 24 or (red / count shl 16) or (green / count shl 8) or blue / count
            }
        }
        return out
    }
}
