/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton

/**
 * A page of the first run (iOS `SpiralOnboardingStyle`, board 2.3): Spark under a halo, the title, [content], and [buttons] after it.
 * The buttons scroll with the content, so where it overflows (a small phone, large text, a long language) they are reached only past
 * what it says, and a screen reader reads it first. No way back is drawn: the first run has none. [overTitle] is a line above the title,
 * read before it.
 */
@Composable
fun SpiralFirstRunPage(
    spark: Spark,
    title: String,
    buttons: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    sparkBadge: ImageVector? = null,
    sparkScale: Float = 1f,
    overTitle: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ElementTheme.colors.bgCanvasDefault)
            .systemBarsPadding(),
    ) {
        val pageHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = pageHeight)
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .spiralReadableWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Smaller with a large font, so that the words come first
            val scale = if (LocalDensity.current.fontScale > 1.5f) sparkScale * 0.6f else sparkScale
            SparkHalo(spark = spark, badge = sparkBadge, scale = scale)
            Spacer(modifier = Modifier.height(16.dp))
            if (overTitle != null) {
                overTitle()
                Spacer(modifier = Modifier.height(8.dp))
            }
            Text(
                text = title,
                style = ElementTheme.typography.fontHeadingXlBold,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
            Spacer(modifier = Modifier.weight(1f).heightIn(min = 24.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                buttons()
            }
        }
    }
}

/** Spark with a soft glow and two rings, as iOS's `OnboardingSparkHalo`; still, so that it never draws a different frame. */
@Composable
private fun SparkHalo(
    spark: Spark,
    badge: ImageVector?,
    scale: Float,
) {
    val accent = ElementTheme.colors.iconAccentPrimary
    val size = 240.dp * scale
    Box(
        modifier = Modifier
            .size(size)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.22f), Color.Transparent),
                    center = center,
                    radius = this.size.minDimension / 2,
                ),
            )
            listOf(170f, 220f).forEach { ring ->
                drawCircle(
                    color = accent.copy(alpha = 0.18f),
                    radius = ring / 240f * this.size.minDimension / 2,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }
        SparkImage(spark = spark, modifier = Modifier.size(210.dp * scale))
        if (badge != null) {
            Badge(icon = badge, size = 44.dp * scale, offset = Offset(70f * scale, -66f * scale))
        }
    }
}

@Composable
private fun Badge(icon: ImageVector, size: Dp, offset: Offset) {
    Box(
        modifier = Modifier
            .offset(x = offset.x.dp, y = offset.y.dp)
            .size(size)
            .background(ElementTheme.colors.iconAccentPrimary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconOnSolidPrimary)
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralFirstRunPagePreview() = ElementPreview {
    SpiralFirstRunPage(
        spark = Spark.Listen,
        sparkBadge = CompoundIcons.NotificationsSolid(),
        title = "Stay in touch",
        content = {
            Text(
                text = "A subtitle that says why.",
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))
            SpiralFirstRunRow(icon = CompoundIcons.Chat(), title = "New messages", subtitle = "From the people you talk to")
        },
        buttons = {
            Button(text = "Allow", onClick = {}, size = ButtonSize.Large, modifier = Modifier.fillMaxWidth())
            TextButton(text = "Not now", onClick = {}, size = ButtonSize.Large, modifier = Modifier.fillMaxWidth())
        },
    )
}
