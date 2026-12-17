/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.threads.list

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/*
 * The threads list's own pages (decision 357, iOS `RoomThreadListScreen.content`): placeholders while the first page is read, the
 * empty page, the failed page with Retry, and the list's foot.
 */

/** A quick answer must not flash the placeholders. */
internal val PLACEHOLDER_DELAY = 250.milliseconds
private const val PLACEHOLDER_ROWS = 6
private val BAR_HEIGHT = 10.dp
private const val SHIMMER_MILLIS = 900
private const val SHIMMER_ALPHA = 0.5f

internal object ThreadsListTags {
    const val PLACEHOLDER_ROW = "threads_list-placeholder_row"
    const val ROW = "threads_list-row"
}

/**
 * Six rows of the list's size, dividers and insets, so that nothing moves when the threads come. They are seen, and read as one
 * «Loading…», only after [PLACEHOLDER_DELAY]; then they shimmer quietly, still under TalkBack or with animations off. A preview draws
 * them at once.
 */
@Composable
internal fun ThreadsListPlaceholders(contentPadding: PaddingValues) {
    val isShown by rememberShownAfterDelay()
    val alpha = shimmerAlpha()
    val label = stringResource(CommonStrings.common_loading)
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = if (isShown) alpha.value else 0f }
            .clearAndSetSemantics { if (isShown) contentDescription = label },
        contentPadding = contentPadding,
        userScrollEnabled = false,
    ) {
        items(PLACEHOLDER_ROWS) { index ->
            ThreadsListPlaceholderRow()
            if (index < PLACEHOLDER_ROWS - 1) {
                HorizontalDivider()
            }
        }
    }
}

/** False until [PLACEHOLDER_DELAY] has passed; true at once in a preview. */
@Composable
internal fun rememberShownAfterDelay(): State<Boolean> {
    val isImmediate = LocalInspectionMode.current
    val isShown = remember { mutableStateOf(isImmediate) }
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY)
        isShown.value = true
    }
    return isShown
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

/**
 * As [ThreadListItemRow], line for line: the avatar; the name and the time; the root's line; the replies' line, as high as its
 * 24 dp avatar. So its height is the real row's at every font size.
 */
@Composable
internal fun ThreadsListPlaceholderRow() {
    Row(
        modifier = Modifier
            .testTag(ThreadsListTags.PLACEHOLDER_ROW)
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterVertically)
                .size(AvatarSize.ThreadsListItem.dp)
                .background(ElementTheme.colors.placeholderBackground, CircleShape)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PlaceholderBar(style = ElementTheme.typography.fontBodyLgMedium, width = 120.dp)
                Spacer(modifier = Modifier.weight(1f))
                PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 36.dp)
            }
            Spacer(modifier = Modifier.height(2.dp))
            PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 200.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(AvatarSize.TimelineThreadLatestEventSender.dp)
                        .background(ElementTheme.colors.placeholderBackground, CircleShape)
                )
                Spacer(modifier = Modifier.width(8.dp))
                PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 140.dp)
            }
        }
    }
}

/** An empty text of [style] with a bar over it, so that it is as high as the text it stands for, whatever the font. */
@Composable
private fun PlaceholderBar(style: TextStyle, width: Dp) {
    val color = ElementTheme.colors.placeholderBackground
    Text(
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
        text = "",
        style = style,
    )
}

/** No thread yet: words, centred, scrolled when the font is large. */
@Composable
internal fun ThreadsListEmpty(contentPadding: PaddingValues) {
    ThreadsListMessage(
        icon = CompoundIcons.Threads(),
        title = stringResource(SpiralStrings.screen_room_thread_list_empty_title),
        message = stringResource(SpiralStrings.screen_room_thread_list_empty_message),
        contentPadding = contentPadding,
        onRetry = null,
    )
}

/** The first read failed: words and Retry, which is the only thing that reads again. */
@Composable
internal fun ThreadsListFailed(contentPadding: PaddingValues, onRetry: () -> Unit) {
    ThreadsListMessage(
        icon = CompoundIcons.Error(),
        title = stringResource(SpiralStrings.screen_room_thread_list_load_failed),
        message = stringResource(SpiralStrings.screen_feed_load_failed_message),
        contentPadding = contentPadding,
        onRetry = onRetry,
    )
}

@Composable
private fun ThreadsListMessage(icon: ImageVector, title: String, message: String, contentPadding: PaddingValues, onRetry: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(32.dp))
        Text(
            text = title,
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = message,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            Button(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
        }
    }
}

/**
 * Under the rows: older threads that failed to load aren't the list's end, so the words and Retry stand there; while a page is read, a
 * spinner in the same place.
 */
@Composable
internal fun ThreadsListFoot(hasFailedToLoad: Boolean, isPaginating: Boolean, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasFailedToLoad) {
            Text(
                text = stringResource(SpiralStrings.screen_room_thread_list_load_failed),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Button(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
        } else {
            // The slot keeps its place; the spinner is drawn, and read, only while a page is read
            if (isPaginating) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Spacer(modifier = Modifier.size(24.dp))
            }
        }
    }
}
