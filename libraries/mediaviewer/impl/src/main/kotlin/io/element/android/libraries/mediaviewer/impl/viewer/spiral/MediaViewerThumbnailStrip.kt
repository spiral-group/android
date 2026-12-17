/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeAudio
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.matrix.ui.media.contentvalidation.collectMediaState
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList

private val STRIP_HEIGHT = 44.dp
private val THUMBNAIL_WIDTH = 30.dp
private val CURRENT_THUMBNAIL_WIDTH = 52.dp
private val THUMBNAIL_GAP = 2.dp
private const val THUMBNAIL_REQUEST_SIZE = 120L

/**
 * The chat's media as thumbnails, oldest first (W10 § 6.1): 44 dp high, 30 dp wide, the current one 52 dp, 2 dp apart,
 * centred on the current one, which it follows. A tap shows that page. Mirrored in right to left with the pager.
 */
@Composable
internal fun MediaViewerThumbnailStrip(
    thumbnails: ImmutableList<ViewerThumbnail>,
    currentPagerKey: Long?,
    count: Int,
    onClick: (ViewerThumbnail) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentIndex = thumbnails.indexOfFirst { it.pagerKey == currentPagerKey }
    // The first frame already has the current thumbnail in the middle: with the side padding, the first visible one is centred.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex.coerceAtLeast(0))
    LaunchedEffect(currentIndex) {
        if (currentIndex >= 0) listState.animateScrollToItem(currentIndex)
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth().testTag(MediaViewerTestTags.STRIP)) {
        // The current thumbnail stops in the middle: half the width before the first and after the last.
        val sidePadding = ((maxWidth - CURRENT_THUMBNAIL_WIDTH) / 2).coerceAtLeast(0.dp)
        LazyRow(
            state = listState,
            modifier = Modifier.height(STRIP_HEIGHT).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = sidePadding),
            horizontalArrangement = Arrangement.spacedBy(THUMBNAIL_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(thumbnails, key = { _, thumbnail -> thumbnail.pagerKey }) { index, thumbnail ->
                val isCurrent = thumbnail.pagerKey == currentPagerKey
                val width by animateDpAsState(if (isCurrent) CURRENT_THUMBNAIL_WIDTH else THUMBNAIL_WIDTH, label = "thumbnail width")
                val description = stringResource(SpiralStrings.screen_media_viewer_position, index + 1, count)
                Box(
                    modifier = Modifier
                        .width(width)
                        .height(STRIP_HEIGHT)
                        .clip(RoundedCornerShape(SpiralRadius.thumbnail / 2)) // as iOS's strip
                        .background(ElementTheme.colors.bgSubtleSecondary)
                        .clickable(role = Role.Button) { onClick(thumbnail) }
                        .semantics {
                            contentDescription = description
                            selected = isCurrent
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val mediaValidation by thumbnail.validationState.collectMediaState(thumbnail.mediaSourceUrl)
                    val thumbnailValidation by thumbnail.validationState.collectMediaState(thumbnail.source?.safeUrl)
                    // A picture only once the content scanner cleared it; anything else shows the kind's glyph.
                    if (thumbnail.source != null && mediaValidation.isValid() && thumbnailValidation.isValid()) {
                        AsyncImage(
                            model = MediaRequestData(thumbnail.source, MediaRequestData.Kind.Thumbnail(THUMBNAIL_REQUEST_SIZE)),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag(MediaViewerTestTags.STRIP_PICTURE),
                        )
                    } else {
                        val mimeType = thumbnail.mediaInfo.mimeType
                        Icon(
                            imageVector = when {
                                mimeType.isMimeTypeVideo() -> CompoundIcons.VideoCallSolid()
                                mimeType.isMimeTypeAudio() -> CompoundIcons.Audio()
                                else -> CompoundIcons.Attachment()
                            },
                            contentDescription = null,
                            tint = ElementTheme.colors.iconSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
