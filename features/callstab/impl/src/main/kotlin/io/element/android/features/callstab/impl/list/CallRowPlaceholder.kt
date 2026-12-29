/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive

private val barHeight = 10.dp
private const val SHIMMER_MILLIS = 900
private const val SHIMMER_ALPHA = 0.5f

/** A row on its way: bars for its texts, laid out as the texts are, so that it has a row's height whatever the font. */
@Composable
internal fun CallRowPlaceholder(alpha: () -> Float, modifier: Modifier = Modifier) {
    CallRowLayout(
        modifier = modifier
            .clearAndSetSemantics {}
            .graphicsLayer { this.alpha = alpha() },
        avatar = { Disc(AvatarSize.RoomListItem.dp) },
        time = { Bar(style = ElementTheme.typography.fontBodySmMedium, width = 32.dp) },
        // The icon's ink, in the middle of its box
        end = { Disc(20.dp) },
    ) {
        Bar(style = ElementTheme.typography.fontBodyLgMedium, width = 120.dp)
        Bar(style = ElementTheme.typography.fontBodyMdRegular, width = 160.dp)
        if (hasLargeFont) Bar(style = ElementTheme.typography.fontBodySmMedium, width = 48.dp)
    }
}

@Composable
private fun Disc(diameter: Dp) {
    Box(
        modifier = Modifier
            .size(diameter)
            .background(ElementTheme.colors.placeholderBackground, CircleShape)
    )
}

/** An empty text, with a bar over its middle. */
@Composable
private fun Bar(style: TextStyle, width: Dp) {
    val color = ElementTheme.colors.placeholderBackground
    Text(
        modifier = Modifier
            .width(width)
            .drawWithContent {
                val height = barHeight.toPx()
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

/** One for all of a list's placeholders, read as they are drawn. */
@Composable
internal fun shimmerAlpha(): () -> Float {
    if (LocalInspectionMode.current || isTalkbackActive()) return { 1f }
    // With the system's animations off Compose does not run it
    val alpha = rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = 1f,
        targetValue = SHIMMER_ALPHA,
        animationSpec = infiniteRepeatable(tween(SHIMMER_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "shimmer",
    )
    return { alpha.value }
}
