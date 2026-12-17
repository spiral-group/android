/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.aPreviewAuthor
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** W12 § 6.7's states of the bell's page. */
class FeedActivityStatePreviewParam : PreviewParameterProvider<FeedActivityState> {
    override val values: Sequence<FeedActivityState>
        get() = sequenceOf(
            aFeedActivityState(),
            aFeedActivityState(revealed = setOf("comment:4"), more = FeedMoreRow.Loading, notices = null),
            aFeedActivityState(content = FeedActivityContent.Shown(isEmpty = true), entries = emptyList()),
            aFeedActivityState(content = FeedActivityContent.Shown(isEmpty = true), entries = emptyList(), notices = null),
            aFeedActivityState(content = FeedActivityContent.Failed, entries = emptyList(), notices = null),
            aFeedActivityState(content = FeedActivityContent.Unavailable, entries = emptyList(), notices = null),
            aFeedActivityState(content = FeedActivityContent.Loading, entries = emptyList(), notices = null),
            aFeedActivityState(more = FeedMoreRow.Failed(FeedError.Transport), line = SyncLine.NoConnection),
        )
}

internal fun aFeedActivityState(
    content: FeedActivityContent = FeedActivityContent.Shown(isEmpty = false),
    entries: List<FeedActivityEntry> = aPreviewActivity(),
    more: FeedMoreRow = FeedMoreRow.Exhausted,
    notices: FeedActivityNoticesRow? = FeedActivityNoticesRow(unread = 1),
    revealed: Set<String> = emptySet(),
    line: SyncLine? = null,
) = FeedActivityState(
    content = content,
    entries = entries.toImmutableList(),
    more = more,
    notices = notices,
    revealed = persistentSetOf<String>().addAll(revealed),
    line = line,
    pages = FeedPages.BUILT,
    eventSink = {},
)

/** As iOS's preview: a like group, a reply, a comment, a sensitive comment of a withheld name, one like. */
internal fun aPreviewActivity(): List<FeedActivityEntry> = listOf(
    anEntry("like:post-1:2026-11-28", FeedActivityKind.Like, 2.minutes, aPreviewAuthor("@taras:spiral.md", "Taras"), total = 4, isUnread = true),
    anEntry("reply:2", FeedActivityKind.Reply, 10.minutes, aPreviewAuthor("@olena:spiral.md", "Olena"), preview = "So true!", isUnread = true),
    anEntry("comment:3", FeedActivityKind.Comment, 30.minutes, aPreviewAuthor("@bob:spiral.md", "bob"), preview = "The kale always survives."),
    anEntry(
        "comment:4",
        FeedActivityKind.Comment,
        45.minutes,
        aPreviewAuthor("@x:spiral.md", null, isNameWithheld = true),
        preview = "…",
        isSensitive = true,
    ),
    anEntry("like:post-1:2026-11-27", FeedActivityKind.Like, 20.hours, aPreviewAuthor("@ann:spiral.md", "Ann")),
)

private fun anEntry(
    id: String,
    kind: FeedActivityKind,
    age: Duration,
    actor: FeedAuthor,
    total: Int = 1,
    preview: String? = null,
    isSensitive: Boolean = false,
    isUnread: Boolean = false,
) = FeedActivityEntry(
    id = id,
    kind = kind,
    at = PREVIEW_NOW - age,
    postId = "post-1",
    commentId = id.substringAfter(':').takeIf { kind != FeedActivityKind.Like },
    actors = persistentListOf(actor),
    total = total,
    preview = preview,
    postPreview = "First frost this morning. The tomatoes did not make it, but the kale is fine.",
    isSensitive = isSensitive,
    isUnread = isUnread,
)
