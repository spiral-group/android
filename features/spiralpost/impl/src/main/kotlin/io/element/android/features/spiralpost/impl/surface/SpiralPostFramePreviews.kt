/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text

// Not named after a recorded preview (tests/spiral-ui/recorded.txt): new looks, drawn for the operator, recorded once approved

/**
 * A running post in its row (W9 § 4.8): the app where the card was (a stand-in drawing here, since a preview has no `:posts`), the expand
 * disc in its top end corner; over a light app and a dark one, and on the widest post.
 */
@PreviewsDayNight
@Composable
internal fun SpiralPostFramePreview() = ElementPreview {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(8.dp)) {
        RunningPost(Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF8B5CF6))), height = 240)
        RunningPost(Brush.linearGradient(listOf(Color(0xFFFFF7E6), Color(0xFFFFE0B2))), height = 240)
        RunningPost(Brush.linearGradient(listOf(Color(0xFF111827), Color(0xFF374151))), height = 85)
    }
}

/** A post open full screen (W9 § 4.8): its sender in the header, the app between it and the shield line. */
@PreviewsDayNight
@Composable
internal fun SpiralPostFullScreenPreview() = ElementPreview {
    SpiralPostFullScreen(sender = viewerSender("@alice:server.org", "Alice Martin", null), onClose = {}) { modifier ->
        Box(modifier.background(Brush.verticalGradient(listOf(Color(0xFF3B82F6), Color(0xFF8B5CF6)))), contentAlignment = Alignment.Center) {
            Text("Where shall we eat on Friday?", color = Color.White, style = ElementTheme.typography.fontHeadingMdBold)
        }
    }
}

/** The viewer while the app moves into it, the move taking long: the post's ground and a spinner. */
@PreviewsDayNight
@Composable
internal fun SpiralPostFullScreenMovingPreview() = ElementPreview {
    SpiralPostFullScreen(sender = viewerSender("@bob:server.org", "Bob", null), onClose = {}) { modifier ->
        Box(modifier, contentAlignment = Alignment.Center) { SpiralPostLateMark() }
    }
}

/**
 * The viewer while the app moves into it (W9 § 4.7, § 4.8): its row's last picture, whole, on the post's ground until the app draws, the
 * move taking long enough for the spinner.
 */
@PreviewsDayNight
@Composable
internal fun SpiralPostStandInMovingPreview() = ElementPreview {
    SpiralPostFullScreen(sender = viewerSender("@bob:server.org", "Bob", null), onClose = {}) { modifier ->
        SpiralPostViewerStandIn(aPostPicture(width = 400, height = 300), postGround, modifier)
    }
}

/** The viewer opened again after the screen was made anew: the post's own full-screen picture until it draws again. */
@PreviewsDayNight
@Composable
internal fun SpiralPostStandInReopenedPreview() = ElementPreview {
    SpiralPostFullScreen(sender = viewerSender("@bob:server.org", "Bob", null), onClose = {}) { modifier ->
        SpiralPostViewerStandIn(aPostPicture(width = 360, height = 640), postGround, modifier)
    }
}

/** A picture of a poll-like post, as `:posts` would take one: its gradient and three options. */
private fun aPostPicture(width: Int, height: Int): ImageBitmap {
    val image = ImageBitmap(width, height)
    val size = Size(width.toFloat(), height.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), size) {
        drawRect(Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF8B5CF6)), end = Offset(size.width, size.height)))
        val barHeight = size.height / 10
        repeat(3) { index ->
            drawRoundRect(
                color = Color.White.copy(alpha = 0.85f),
                topLeft = Offset(size.width * 0.1f, size.height * 0.35f + index * barHeight * 1.5f),
                size = Size(size.width * (0.8f - index * 0.15f), barHeight),
                cornerRadius = CornerRadius(barHeight / 2),
            )
        }
    }
    return image
}

@Composable
private fun RunningPost(app: Brush, height: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(SpiralRadius.block)),
    ) {
        Box(Modifier.fillMaxSize().background(app))
        SpiralPostExpandDisc(onClick = {}, modifier = Modifier.align(Alignment.TopEnd))
    }
}
