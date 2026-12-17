/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.event.GalleryItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.libraries.designsystem.components.blurhash.blurHashBackground
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationValue
import io.element.android.libraries.matrix.ui.media.contentvalidation.collectMediaState
import io.element.android.libraries.matrix.ui.media.contentvalidation.rememberEventContentValidationState
import io.element.android.libraries.spiral.timeline.BubbleLayout
import io.element.android.libraries.spiralrules.media.GalleryMosaic
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.time.formatShort
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * An album's pictures as a mosaic by their shapes, as wide as the bubble, 2 dp apart (W3 § 8.1; iOS `GalleryGridView`): the first five,
 * the last showing `+N` over its picture when there are more. Its size comes from the pictures' declared sizes, so nothing moves when they
 * load. One TalkBack element, with an action per picture.
 */
@Composable
internal fun SpiralAlbumView(
    eventId: EventId?,
    content: TimelineItemGalleryContent,
    onGalleryItemClick: (Int) -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val items = content.items
    val ratios = remember(items) { items.map { it.ratio() } }
    val overflow = GalleryMosaic.overflowCount(items.size)
    val visible = items.take(GalleryMosaic.MAX_VISIBLE_TILES)
    val pictureLabel = stringResource(CommonStrings.common_image)
    val videoLabel = stringResource(CommonStrings.common_video)
    val actions = remember(visible, pictureLabel, videoLabel) {
        visible.mapIndexed { index, item ->
            CustomAccessibilityAction("${if (item.type == GalleryItem.Type.Video) videoLabel else pictureLabel} ${index + 1}") {
                onGalleryItemClick(index)
                true
            }
        }
    }
    val description = content.caption ?: pictureLabel
    Layout(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = description
            customActions = actions
        },
        content = {
            visible.forEachIndexed { index, item ->
                AlbumTile(
                    eventId = eventId,
                    item = item,
                    remainingCount = if (index == visible.lastIndex) overflow else 0,
                    onClick = { onGalleryItemClick(index) },
                    onLongClick = onLongClick,
                )
            }
        },
    ) { measurables, constraints ->
        val widestPx = BubbleLayout.MAX_WIDTH.dp.roundToPx()
        val widthPx = if (constraints.hasBoundedWidth) minOf(constraints.maxWidth, widestPx) else IDEAL_WIDTH.dp.roundToPx()
        // In pixels, so the tiles meet without a seam; the gap is the mosaic's 2 dp
        val mosaic = GalleryMosaic.of(ratios, width = widthPx.toDouble(), spacing = (GalleryMosaic.SPACING * density).toDouble())
        val placeables = measurables.mapIndexed { index, measurable ->
            val frame = mosaic.frames[index]
            measurable.measure(Constraints.fixed(frame.width.roundToInt(), frame.height.roundToInt()))
        }
        layout(widthPx, ceil(mosaic.height).toInt()) {
            placeables.forEachIndexed { index, placeable ->
                val frame = mosaic.frames[index]
                // Right to left mirrors the album as a whole
                placeable.placeRelative(frame.x.roundToInt(), frame.y.roundToInt())
            }
        }
    }
}

private fun GalleryItem.ratio(): Double? {
    val width = width ?: thumbnailWidth ?: return null
    val height = height ?: thumbnailHeight ?: return null
    return if (width > 0 && height > 0) width.toDouble() / height else null
}

@Composable
private fun AlbumTile(
    eventId: EventId?,
    item: GalleryItem,
    remainingCount: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    // As upstream's tile: each picture is checked on its own
    val validationState = rememberEventContentValidationState(eventId, needsValidation = true)
    val thumbnail by validationState.collectMediaState(item.thumbnailSource?.safeUrl)
    val media by validationState.collectMediaState(item.mediaSource.safeUrl)
    val validation = remember(thumbnail, media) {
        when {
            thumbnail.isInvalid() || media.isInvalid() -> ContentValidationValue.Invalid
            thumbnail.hasUnrecoverableError() || media.hasUnrecoverableError() ->
                listOf(thumbnail, media).first { it is ContentValidationValue.UnrecoverableError }
            thumbnail.isLoading() || media.isLoading() -> ContentValidationValue.Loading
            else -> media
        }
    }
    Box(
        modifier = Modifier
            .blurHashBackground(item.blurhash, alpha = 0.9f)
            .then(if (validation.isValid()) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            modifier = Modifier.fillMaxSize(),
            model = item.thumbnailMediaRequestData,
            contentScale = ContentScale.Crop,
            alignment = Alignment.Center,
            contentDescription = null,
        )
        when {
            validation.isLoading() -> CircularProgressIndicator()
            validation.hasError() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCriticalSubtle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = CompoundIcons.Error(), tint = ElementTheme.colors.iconCriticalPrimary, contentDescription = null)
            }
            remainingCount > 0 -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgSubtleTertiary.copy(alpha = OVERFLOW_DIM)),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "+$remainingCount", color = ElementTheme.colors.textPrimary, style = ElementTheme.typography.fontHeadingSmMedium)
            }
            item.type == GalleryItem.Type.Video -> VideoChip(item)
        }
    }
}

/** A video tile's length, in a capsule at its bottom start. */
@Composable
private fun VideoChip(item: GalleryItem) {
    Box(modifier = Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.BottomStart) {
        Row(
            modifier = Modifier
                .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = CompoundIcons.VideoCallSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconPrimary,
                modifier = Modifier.size(14.dp)
            )
            // At large text sizes the length would cover the tile: the glyph alone says it's a video (W3 § 15.6)
            if (LocalDensity.current.fontScale < LARGE_TEXT_SCALE) {
                Text(
                    text = item.duration.formatShort(),
                    style = ElementTheme.typography.fontBodyXsRegular,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

/** The width when nothing bounds it, the tallest a single picture is drawn (iOS `GalleryGridView.idealWidth`). */
private const val IDEAL_WIDTH = 300
private const val OVERFLOW_DIM = 0.7f
