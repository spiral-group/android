/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive

private val barHeight = 10.dp
private const val SHIMMER_MILLIS = 900
private const val SHIMMER_ALPHA = 0.5f

/** The rows of a list that is read: one element to a screen reader, and nothing to scroll. */
@Composable
internal fun ChatRowPlaceholders(
    count: Int,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(CommonStrings.common_loading)
    val alpha = shimmerAlpha()
    // A list, so that the row that the screen cuts keeps its height
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics { contentDescription = label }
            .graphicsLayer { this.alpha = alpha.value },
        userScrollEnabled = false,
    ) {
        items(count) { index ->
            ChatRowPlaceholder()
            if (index != count - 1) {
                ChatRowDivider()
            }
        }
    }
}

/** A row with bars for its texts: it lays the same texts out, so that it has a row's height whatever the font. */
@Composable
internal fun ChatRowPlaceholder(modifier: Modifier = Modifier) {
    ChatRowLayout(
        modifier = modifier,
        avatar = {
            Box(
                modifier = Modifier
                    .size(AvatarSize.RoomListItem.dp)
                    .background(ElementTheme.colors.placeholderBackground, CircleShape)
            )
        },
    ) {
        if (hasLargeFont) {
            Bar(style = ElementTheme.typography.fontBodyLgMedium, width = 140.dp)
            Bar(style = ElementTheme.typography.fontBodySmMedium, width = 48.dp)
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Bar(style = ElementTheme.typography.fontBodyLgMedium, width = 120.dp)
                Spacer(modifier = Modifier.weight(1f))
                Bar(style = ElementTheme.typography.fontBodySmMedium, width = 36.dp)
            }
        }
        Bar(style = ElementTheme.typography.fontBodyMdRegular, width = 180.dp, lines = 2)
    }
}

/** An empty text, with a bar over the middle of its first line. */
@Composable
private fun Bar(
    style: TextStyle,
    width: Dp,
    lines: Int = 1,
) {
    val color = ElementTheme.colors.placeholderBackground
    Text(
        modifier = Modifier
            .width(width)
            .drawWithContent {
                val height = barHeight.toPx()
                drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, (size.height / lines - height) / 2),
                    size = Size(size.width, height),
                    cornerRadius = CornerRadius(height / 2),
                )
            },
        text = "",
        style = style,
        minLines = lines,
    )
}

@Composable
private fun shimmerAlpha(): State<Float> {
    if (LocalInspectionMode.current || isTalkbackActive()) return remember { mutableFloatStateOf(1f) }
    // With the system's animations off Compose does not run it
    return rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = 1f,
        targetValue = SHIMMER_ALPHA,
        animationSpec = infiniteRepeatable(tween(SHIMMER_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "shimmer",
    )
}

@PreviewsDayNight
@Composable
internal fun ChatRowPlaceholderPreview() = ElementPreview {
    Column {
        ChatRowPlaceholder()
        ChatRowDivider()
        ChatRowPlaceholder()
    }
}

@Preview(fontScale = 1.5f)
@Composable
internal fun ChatRowPlaceholderLargeFontPreview() = ElementPreview {
    ChatRowPlaceholder()
}
