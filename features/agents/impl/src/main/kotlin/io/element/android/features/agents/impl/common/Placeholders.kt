/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/** A quick answer must not flash the placeholders (W5 § 1). */
internal val PLACEHOLDER_DELAY = 250.milliseconds

/**
 * What stands for something that is read: [content], which has the size of what it stands for, takes its place at once and is seen
 * after [PLACEHOLDER_DELAY], so that what is under it never moves. A preview draws it at once.
 */
@Composable
internal fun AfterPlaceholderDelay(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isImmediate = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isImmediate) }
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY)
        isShown = true
    }
    Box(modifier = modifier.alpha(if (isShown) 1f else 0f)) {
        content()
    }
}

/** One «Loading…» for a screen reader over placeholders that it doesn't read. */
@Composable
internal fun Modifier.loadingSemantics(): Modifier {
    val label = stringResource(CommonStrings.common_loading)
    return clearAndSetSemantics { contentDescription = label }
}

/**
 * Hidden from a screen reader, with all it holds (a field's frame too): the placeholder that says «Loading…» for the screen is another.
 * Compose hides only the node that says so, so its descendants are cleared.
 */
internal fun Modifier.silentPlaceholder(): Modifier = clearAndSetSemantics { hideFromAccessibility() }

/** An empty text of [style] with a bar over its first line, so that it is as high as the text it stands for, whatever the font. */
@Composable
internal fun PlaceholderBar(
    style: TextStyle,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val color = ElementTheme.colors.placeholderBackground
    Text(
        modifier = modifier
            .width(width)
            .drawWithContent {
                val height = BAR_HEIGHT.toPx().coerceAtMost(size.height)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, (size.height - height) / 2),
                    size = Size(size.width, height),
                    cornerRadius = CornerRadius(height / 2),
                )
            },
        text = "",
        style = style,
    )
}

/**
 * [text] as a placeholder (iOS's redacted text): laid out as the text, so as high and as wide as it, with a bar over each of its lines
 * instead of its letters. A row of real words drawn so keeps the size it has once they show.
 */
@Composable
internal fun PlaceholderText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val color = ElementTheme.colors.placeholderBackground
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        modifier = modifier.drawWithContent {
            val result = layout ?: return@drawWithContent
            for (line in 0 until result.lineCount) {
                val top = result.getLineTop(line)
                val lineHeight = result.getLineBottom(line) - top
                val height = BAR_HEIGHT.toPx().coerceAtMost(lineHeight)
                val left = min(result.getLineLeft(line), result.getLineRight(line))
                val width = abs(result.getLineRight(line) - result.getLineLeft(line))
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, top + (lineHeight - height) / 2),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(height / 2),
                )
            }
        },
        text = text,
        onTextLayout = { layout = it },
    )
}

/** A round placeholder of an avatar. */
@Composable
internal fun PlaceholderCircle(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .background(ElementTheme.colors.placeholderBackground, CircleShape)
    )
}

/** A row of a list with a leading icon and one or two lines, as a [io.element.android.libraries.designsystem.theme.components.ListItem]. */
@Composable
internal fun PlaceholderListRow(
    modifier: Modifier = Modifier,
    hasSupportingLine: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceholderCircle(size = 24.dp)
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 160.dp)
            if (hasSupportingLine) {
                PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 100.dp)
            }
        }
    }
}

private val BAR_HEIGHT = 10.dp

@PreviewsDayNight
@Composable
internal fun PlaceholderListRowPreview() = ElementPreview {
    Column(modifier = Modifier.loadingSemantics()) {
        PlaceholderListRow()
        Spacer(modifier = Modifier.height(8.dp))
        PlaceholderListRow(hasSupportingLine = false)
    }
}
