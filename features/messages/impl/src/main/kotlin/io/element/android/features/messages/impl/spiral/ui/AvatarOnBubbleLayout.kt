/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.libraries.spiral.timeline.BubbleLayout

/**
 * A message row's layout: the sender's avatar column (when the row has one), then a column of [head] and [tail] children, packed at
 * the end for [isMine] and at the start otherwise. The avatar stands on the bottom of [head]'s last child, the bubble, whatever
 * [tail] hangs under it (reactions, the thread summary, the failure label).
 *
 * It measures its children once and places them only when it is placed itself. The row it replaces did the same with an alignment
 * line read by a `Row`, which lays out (places) the column's subtree while the row is being measured; when the lazy list's prefetch
 * premeasured such a row, Compose UI 1.12's RectManager threw "LayoutNode … not found in RectList" and the app crashed on a fling
 * (ANDROID-PLAN «The release build crashes when the timeline is flung with animations on»).
 *
 * Each child is measured with the column's width limit ([BubbleLayout.MAX_WIDTH] or the room the avatar leaves, whichever is less)
 * and aligned to the column's end for [isMine], to its start otherwise, [spacing] apart, as the `Column` it replaces.
 */
@Composable
internal fun AvatarOnBubbleLayout(
    isMine: Boolean,
    avatar: (@Composable () -> Unit)?,
    head: @Composable () -> Unit,
    tail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    avatarWidth: Dp = BubbleLayout.AVATAR.dp,
    avatarGap: Dp = BubbleLayout.AVATAR_GAP.dp,
    maxColumnWidth: Dp = BubbleLayout.MAX_WIDTH.dp,
    spacing: Dp = 4.dp,
) {
    val avatarContent: @Composable () -> Unit = avatar ?: {}
    Layout(
        contents = listOf(avatarContent, head, tail),
        modifier = modifier,
    ) { (avatarMeasurables, headMeasurables, tailMeasurables), constraints ->
        val hasAvatarColumn = avatar != null
        val avatarColumnWidth = if (hasAvatarColumn) (avatarWidth + avatarGap).roundToPx() else 0
        val spacingPx = spacing.roundToPx()
        val avatarWidthPx = avatarWidth.roundToPx()
        val avatarPlaceable = avatarMeasurables.firstOrNull()?.measure(Constraints(avatarWidthPx, avatarWidthPx, 0, constraints.maxHeight))
        val columnMaxWidth = minOf(maxColumnWidth.roundToPx(), (constraints.maxWidth - avatarColumnWidth).coerceAtLeast(0))
        // In a bounded height (a preview, not the lazy list), each child gets what the ones above it leave, as in a Column
        var used = 0
        val column = (headMeasurables + tailMeasurables).map { measurable ->
            val maxHeight = if (constraints.hasBoundedHeight) (constraints.maxHeight - used).coerceAtLeast(0) else Constraints.Infinity
            measurable.measure(Constraints(maxWidth = columnMaxWidth, maxHeight = maxHeight)).also { used += it.height + spacingPx }
        }
        val headCount = headMeasurables.size
        val columnWidth = column.maxOfOrNull(Placeable::width) ?: 0
        // Each child's top within the column, as a Column spaced by [spacing]
        val tops = column.runningFold(0) { top, placeable -> top + placeable.height + spacingPx }
        val columnHeight = if (column.isEmpty()) 0 else tops[column.size] - spacingPx
        val bubbleBottom = if (headCount == 0) 0 else tops[headCount] - spacingPx
        // The avatar's bottom and the bubble's bottom on one line, as a Row aligning both by it
        val avatarHeight = avatarPlaceable?.height ?: 0
        val line = maxOf(avatarHeight, bubbleBottom)
        val avatarY = line - avatarHeight
        val columnY = line - bubbleBottom
        val height = maxOf(avatarY + avatarHeight, columnY + columnHeight).coerceIn(constraints.minHeight, constraints.maxHeight)
        val contentWidth = avatarColumnWidth + columnWidth
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else contentWidth.coerceAtLeast(constraints.minWidth)
        val start = if (isMine) width - contentWidth else 0
        layout(width, height) {
            avatarPlaceable?.placeRelative(start, avatarY)
            val columnX = start + avatarColumnWidth
            column.forEachIndexed { index, placeable ->
                placeable.placeRelative(columnX + if (isMine) columnWidth - placeable.width else 0, columnY + tops[index])
            }
        }
    }
}
