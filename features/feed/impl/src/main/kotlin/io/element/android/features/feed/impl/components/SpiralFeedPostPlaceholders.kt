/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** A quick answer must not flash the placeholders (W12 § 6, `SpiralPreloader`). */
private val PLACEHOLDER_DELAY = 250.milliseconds

/**
 * [count] posts as the card draws them (three on Latest, two on an author's page, one for a post), of its paddings and lines, the
 * first as the pinned card when one is expected (W12 § 6.1): what
 * comes in their place takes their room, so nothing below moves. Seen after a short delay; TalkBack hears «Loading…» once.
 */
@Composable
internal fun SpiralFeedPostPlaceholders(
    showsPinned: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    count: Int = 3,
) {
    val label = stringResource(CommonStrings.common_loading)
    var isShown by remember { mutableStateOf(false) }
    val isPreview = LocalInspectionMode.current
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY)
        isShown = true
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .alpha(if (isShown || isPreview) 1f else 0f)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        if (showsPinned) {
            Box(
                modifier = Modifier
                    .padding(8.dp)
                    // The pinned card's own faint tint, so its bars show on it
                    .background(ElementTheme.colors.bgAccentSelected.let { it.copy(alpha = it.alpha / 2) }, RoundedCornerShape(SpiralRadius.listCard))
                    .padding(horizontal = 12.dp),
            ) {
                PlaceholderPost(lines = 4)
            }
        }
        repeat(if (showsPinned) count - 1 else count) {
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                PlaceholderPost(lines = 3)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun PlaceholderPost(lines: Int) {
    val body = ElementTheme.typography.fontBodyLgRegular
    Row(modifier = Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .background(ElementTheme.colors.placeholderBackground, CircleShape)
        )
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlaceholderBar(style = ElementTheme.typography.fontBodyLgMedium, width = 120.dp)
            Column {
                repeat(lines) { line ->
                    PlaceholderBar(style = body, width = if (line == lines - 1) 160.dp else 260.dp)
                }
            }
            // The like, comment and share row.
            Spacer(modifier = Modifier.height(ENGAGEMENT_BAR_HEIGHT))
        }
    }
}

/** An empty text of [style] with a bar over its line, as high as the text it stands for whatever the font. */
@Composable
private fun PlaceholderBar(style: TextStyle, width: Dp) {
    val color = ElementTheme.colors.placeholderBackground
    Text(
        text = "",
        style = style,
        modifier = Modifier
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
    )
}

private val BAR_HEIGHT = 10.dp

@PreviewsDayNight
@Composable
internal fun SpiralFeedPostPlaceholdersPreview() = ElementPreview {
    SpiralFeedPostPlaceholders(showsPinned = true, contentPadding = PaddingValues(0.dp))
}
