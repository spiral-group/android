/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.aPreviewAuthor
import io.element.android.libraries.feed.api.model.FeedLiker
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import kotlinx.collections.immutable.toImmutableList

/** W12 § 6.7's states of the likers. */
class FeedLikersStatePreviewParam : PreviewParameterProvider<FeedLikersState> {
    override val values: Sequence<FeedLikersState>
        get() = sequenceOf(
            aFeedLikersState(),
            aFeedLikersState(more = FeedMoreRow.Loading),
            aFeedLikersState(content = FeedLikersContent.Shown(isEmpty = true), likers = emptyList()),
            aFeedLikersState(content = FeedLikersContent.Failed, likers = emptyList()),
            aFeedLikersState(content = FeedLikersContent.NotAvailable, likers = emptyList()),
        )
}

internal fun aFeedLikersState(
    content: FeedLikersContent = FeedLikersContent.Shown(isEmpty = false),
    likers: List<FeedLiker> = listOf(
        FeedLiker(aPreviewAuthor(userId = "@taras:spiral.md", name = "Taras"), PREVIEW_NOW),
        FeedLiker(aPreviewAuthor(userId = "@olena:spiral.md", name = "Olena"), PREVIEW_NOW),
        FeedLiker(aPreviewAuthor(userId = "@spiral:spiral.md", name = "Spiral", isOfficial = true), PREVIEW_NOW),
        FeedLiker(aPreviewAuthor(userId = "@x:spiral.md", name = null, isNameWithheld = true), PREVIEW_NOW),
        FeedLiker(aPreviewAuthor(userId = "@bob:spiral.md", name = "bob"), PREVIEW_NOW),
    ),
    more: FeedMoreRow = FeedMoreRow.Exhausted,
) = FeedLikersState(content = content, likers = likers.toImmutableList(), more = more, eventSink = {})
