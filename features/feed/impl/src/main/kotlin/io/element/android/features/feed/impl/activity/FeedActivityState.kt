/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import androidx.compose.runtime.Immutable
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet

/** The bell's page (W12 § 6.7). */
@Immutable
data class FeedActivityState(
    val content: FeedActivityContent,
    val entries: ImmutableList<FeedActivityEntry>,
    val more: FeedMoreRow,
    /** The «From Spiral» row on top, and its count; `null` when it doesn't show. */
    val notices: FeedActivityNoticesRow?,
    /** The sensitive entries the person showed on this page. */
    val revealed: ImmutableSet<String>,
    val line: SyncLine?,
    val pages: FeedPages,
    val eventSink: (FeedActivityEvent) -> Unit,
)

/** «From Spiral»: the notices, with the server's unread count. */
@Immutable
data class FeedActivityNoticesRow(val unread: Int)

@Immutable
sealed interface FeedActivityContent {
    data object Loading : FeedActivityContent

    /** [isEmpty]: the end was read and nothing is there. */
    data class Shown(val isEmpty: Boolean) : FeedActivityContent

    data object Unavailable : FeedActivityContent

    data object Failed : FeedActivityContent
}

sealed interface FeedActivityEvent {
    data object Retry : FeedActivityEvent

    data class LoadMore(val asked: Boolean) : FeedActivityEvent

    data class Reveal(val entryId: String) : FeedActivityEvent
}
