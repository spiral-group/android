/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * A line and what stands after it, at the end of the width it is given. Of what [tail] holds, fullest first, the first that fits beside the
 * whole line stands there, or none, and only then does the line give way.
 */
@Composable
internal fun LineAndTail(line: @Composable () -> Unit, tail: @Composable () -> Unit, gap: Dp, modifier: Modifier = Modifier) {
    Layout(contents = listOf(line, tail), modifier = modifier) { (lines, tails), constraints ->
        val space = gap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val words = lines.sumOf { it.maxIntrinsicWidth(loose.maxHeight) }
        val after = tails.map { it.measure(loose.copy(maxWidth = Constraints.Infinity)) }.firstOrNull { words + space + it.width <= loose.maxWidth }
        val whole = lines.map { it.measure(loose) }
        val width = maxOf(whole.sumOf { it.width } + if (after != null) space + after.width else 0, constraints.minWidth)
        val height = maxOf(whole.maxOf { it.height }, after?.height ?: 0, constraints.minHeight)
        layout(width, height) {
            var x = 0
            for (one in whole) {
                one.placeRelative(x, (height - one.height) / 2)
                x += one.width
            }
            after?.placeRelative(width - after.width, (height - after.height) / 2)
        }
    }
}
