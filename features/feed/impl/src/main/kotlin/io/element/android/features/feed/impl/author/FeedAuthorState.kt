/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import androidx.compose.runtime.Immutable
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet

/** An author's page, or the person's own posts (W12 § 6.6). */
@Immutable
data class FeedAuthorState(
    /** `null` until something says who they are: a page opened with only an id draws it from the posts it reads. */
    val header: FeedAuthorHeader?,
    val isOwn: Boolean,
    val content: FeedAuthorContent,
    val posts: ImmutableList<FeedPost>,
    val more: FeedMoreRow,
    /** Not for the person's own page, a withheld name or Spiral's account. */
    val canMessage: Boolean,
    /** Not for the person's own page or Spiral's account. */
    val canBlock: Boolean,
    val isBlocked: Boolean,
    val isOpeningChat: Boolean,
    val isBlocking: Boolean,
    val dialog: FeedAuthorDialog?,
    val revealed: ImmutableSet<String>,
    /** The cards' pages; the author's own isn't one here. */
    val pages: FeedPages,
    val line: SyncLine?,
    val eventSink: (FeedAuthorEvent) -> Unit,
)

@Immutable
data class FeedAuthorHeader(
    val userId: String,
    val name: String?,
    val avatarUrl: String?,
    /** Plain text; its links aren't links (W12 § 6.6). */
    val bio: String?,
    val isOfficial: Boolean,
    val isNameWithheld: Boolean,
)

@Immutable
sealed interface FeedAuthorContent {
    /** Two placeholder posts. */
    data object Loading : FeedAuthorContent

    /** [isEmpty]: the end was read and there is nothing. */
    data class Posts(val isEmpty: Boolean) : FeedAuthorContent

    data object NotAvailable : FeedAuthorContent

    data object Unavailable : FeedAuthorContent

    data object Failed : FeedAuthorContent
}

@Immutable
sealed interface FeedAuthorDialog {
    data object ConfirmStartChat : FeedAuthorDialog

    data object ChatFailed : FeedAuthorDialog

    data object ConfirmBlock : FeedAuthorDialog

    data object BlockFailed : FeedAuthorDialog

    data object ConfirmUnblock : FeedAuthorDialog

    data object UnblockFailed : FeedAuthorDialog
}

sealed interface FeedAuthorEvent {
    data object Retry : FeedAuthorEvent

    data class LoadMore(val asked: Boolean) : FeedAuthorEvent

    data class Card(val postId: String, val action: FeedCardAction) : FeedAuthorEvent

    data object Message : FeedAuthorEvent

    data object ConfirmStartChat : FeedAuthorEvent

    data object Block : FeedAuthorEvent

    data object ConfirmBlock : FeedAuthorEvent

    data object Unblock : FeedAuthorEvent

    data object ConfirmUnblock : FeedAuthorEvent

    data object DismissDialog : FeedAuthorEvent
}
