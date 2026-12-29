/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/** «This is AI, not a person», in the time's size and colour (operator, 2026-12-28: small, grey, unobtrusive). */
@Composable
internal fun SpiralAiNoticeLine(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(SpiralStrings.screen_room_timeline_ai_notice),
        style = ElementTheme.typography.fontBodyXsRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = modifier,
    )
}

/**
 * A reply's text, the [content], and under it the [notice] at the start with the [time] at the end. They share a line when it holds both; otherwise the
 * notice stands above the time, on as many lines as it needs, so a large text size cuts nothing.
 *
 * The [notice] brings its own space on both sides: beside the time it is the gap, above it the bubble's inset.
 * [contentDirection] is the text's own: a text of the other direction keeps to its own side. The line keeps the screen's.
 */
@Composable
internal fun SpiralAiNoticeLayout(
    contentDirection: LayoutDirection,
    notice: @Composable () -> Unit,
    time: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(contents = listOf(content, notice, time), modifier = modifier) { (contents, notices, times), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val text = contents.single().measure(loose)
        val line = notices.single().measure(loose)
        val info = times.single().measure(loose)
        val isOneLine = line.width + info.width <= constraints.maxWidth
        val footWidth = if (isOneLine) line.width + info.width else maxOf(line.width, info.width)
        val footHeight = if (isOneLine) maxOf(line.height, info.height) else line.height + info.height
        val width = constraints.constrainWidth(maxOf(text.width, footWidth))
        val height = constraints.constrainHeight(text.height + footHeight)
        layout(width, height) {
            text.place(x = if (contentDirection == LayoutDirection.Ltr) 0 else width - text.width, y = 0)
            line.placeRelative(x = 0, y = if (isOneLine) text.height + (footHeight - line.height) / 2 else text.height)
            info.placeRelative(x = width - info.width, y = if (isOneLine) text.height + (footHeight - info.height) / 2 else text.height + line.height)
        }
    }
}
