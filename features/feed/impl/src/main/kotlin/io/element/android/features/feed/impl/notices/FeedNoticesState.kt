/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import androidx.compose.runtime.Immutable
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList

/** «From Spiral» (W12 § 6.8). */
@Immutable
data class FeedNoticesState(
    val content: FeedNoticesContent,
    val notices: ImmutableList<FeedNotice>,
    val more: FeedMoreRow,
    val line: SyncLine?,
    val pages: FeedPages,
    val eventSink: (FeedNoticesEvent) -> Unit,
)

@Immutable
sealed interface FeedNoticesContent {
    data object Loading : FeedNoticesContent

    /** [isEmpty]: the end was read and nothing is there. */
    data class Shown(val isEmpty: Boolean) : FeedNoticesContent

    data object Unavailable : FeedNoticesContent

    data object Failed : FeedNoticesContent
}

sealed interface FeedNoticesEvent {
    data object Retry : FeedNoticesEvent

    data class LoadMore(val asked: Boolean) : FeedNoticesEvent

    /** The notice's row came on screen. */
    data class Appeared(val noticeId: String) : FeedNoticesEvent
}
