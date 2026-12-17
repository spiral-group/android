/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.gallery.spiral

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.mediaviewer.impl.model.MediaItem
import io.element.android.libraries.mediaviewer.impl.model.id
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList

/** A thumbnail's kind, with Element's words for it: with its place in the gallery, and without one. */
internal enum class ThumbnailKind(@StringRes val numbered: Int, @StringRes val plain: Int) {
    Image(CommonStrings.a11y_gallery_image, CommonStrings.common_image),
    Video(CommonStrings.a11y_gallery_video, CommonStrings.common_video),
    Scanning(CommonStrings.a11y_gallery_scanning, CommonStrings.common_loading),
    FailedScan(CommonStrings.a11y_gallery_failed_scan, CommonStrings.content_scanner_unsafe_title),
}

/**
 * What a screen reader says for a thumbnail of Media and files: its kind and place in the gallery, with Element's own words
 * («Gallery, image 3»), then its file's name when it has one. The place tells apart two files of one name (a phone's «image.jpg»);
 * a video's length, drawn on the thumbnail, follows. A thumbnail without a place ([thumbnailPositions] doesn't know it) says its
 * kind alone («Image»).
 */
@Composable
internal fun thumbnailDescription(kind: ThumbnailKind, position: Int?, filename: String): String {
    val kindText = if (position != null) stringResource(kind.numbered, position) else stringResource(kind.plain)
    return if (filename.isBlank()) kindText else "$kindText, $filename"
}

/** Each thumbnail's place among the gallery's media, from 1 in the list's order (newest first); a date or the loader has none. */
internal fun thumbnailPositions(items: ImmutableList<MediaItem>): Map<UniqueId, Int> =
    items.filterIsInstance<MediaItem.Event>().withIndex().associate { (index, event) -> event.id() to index + 1 }
