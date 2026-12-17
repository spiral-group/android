/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

/** A part of the shadow's texture and where it lies on the view, in pixels; stretched when the sizes differ. */
internal data class ShadowSlice(
    val srcX: Int,
    val srcY: Int,
    val srcWidth: Int,
    val srcHeight: Int,
    val dstX: Int,
    val dstY: Int,
    val dstWidth: Int,
    val dstHeight: Int,
)

/**
 * How a shadow's square texture lies round a view of [width] by [height]: its corners as they are, the pixel between them stretched.
 * The texture is a rounded square blurred over [pad] pixels on each side, whose corners take [cap] pixels, the largest radius. The shadow
 * is moved down by [offsetY].
 *
 * Under a view that [isCovered] by a solid surface of the same shape nothing shows, so nothing is drawn there: only the corners and, along
 * the straight edges, what lies outside. A shadow drawn whole under every bubble is a second full layer of blending, which cost a budget
 * phone's GPU a third of a chat's frame (`benchmark/timeline/BASELINE.md`). A view with no straight edge to stretch, smaller than its
 * corners, takes the whole texture: that is a capsule of an odd height too, its radius rounded up.
 */
internal fun shadowSlices(width: Int, height: Int, pad: Int, cap: Int, offsetY: Int, isCovered: Boolean): List<ShadowSlice> {
    if (width <= 0 || height <= 0) return emptyList()
    val corner = pad + cap
    val side = 2 * corner + 1
    if (width < 2 * cap || height < 2 * cap) {
        return listOf(ShadowSlice(0, 0, side, side, -pad, offsetY - pad, width + 2 * pad, height + 2 * pad))
    }
    // How far an edge's strip runs on under the surface. Moved down, a side's strip ends beside the first rows of the bottom corner's
    // curve, and the surface's own edge is blended: both are within it.
    val lap = offsetY + 1
    val isRing = isCovered && cap > lap
    val middleWidth = width - 2 * cap
    val middleHeight = height - 2 * cap
    val sides = if (isRing) pad + lap else corner
    val bottom = if (isRing) pad + 1 + offsetY else corner
    // The top strip is moved onto the surface by the offset, so its part over the padding is enough
    val top = if (isRing) pad else corner
    return listOfNotNull(
        ShadowSlice(0, 0, corner, corner, -pad, offsetY - pad, corner, corner),
        ShadowSlice(side - corner, 0, corner, corner, width - cap, offsetY - pad, corner, corner),
        ShadowSlice(0, side - corner, corner, corner, -pad, offsetY + height - cap, corner, corner),
        ShadowSlice(side - corner, side - corner, corner, corner, width - cap, offsetY + height - cap, corner, corner),
        ShadowSlice(0, corner, sides, 1, -pad, offsetY + cap, sides, middleHeight),
        ShadowSlice(side - sides, corner, sides, 1, width + pad - sides, offsetY + cap, sides, middleHeight),
        ShadowSlice(corner, 0, 1, top, cap, offsetY - pad, middleWidth, top),
        ShadowSlice(corner, side - bottom, 1, bottom, cap, offsetY + height + pad - bottom, middleWidth, bottom),
        ShadowSlice(corner, corner, 1, 1, cap, offsetY + cap, middleWidth, middleHeight).takeUnless { isRing },
    ).filter { it.dstWidth > 0 && it.dstHeight > 0 }
}
