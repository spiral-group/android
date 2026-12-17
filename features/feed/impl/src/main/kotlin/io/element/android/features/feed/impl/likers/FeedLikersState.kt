/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

import androidx.compose.runtime.Immutable
import io.element.android.libraries.feed.api.model.FeedLiker
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import kotlinx.collections.immutable.ImmutableList

/** Who liked a post (W12 § 6.7). */
@Immutable
data class FeedLikersState(
    val content: FeedLikersContent,
    /** Blocked people left out. */
    val likers: ImmutableList<FeedLiker>,
    val more: FeedMoreRow,
    val eventSink: (FeedLikersEvent) -> Unit,
)

@Immutable
sealed interface FeedLikersContent {
    data object Loading : FeedLikersContent

    /** [isEmpty]: the end was read and nobody is there to show. */
    data class Shown(val isEmpty: Boolean) : FeedLikersContent

    /** The post is gone. */
    data object NotAvailable : FeedLikersContent

    data object Unavailable : FeedLikersContent

    data object Failed : FeedLikersContent
}

sealed interface FeedLikersEvent {
    data object Retry : FeedLikersEvent

    data class LoadMore(val asked: Boolean) : FeedLikersEvent
}
