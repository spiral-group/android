/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiralrules.feed.FeedText
import io.element.android.libraries.spiralrules.feed.FeedTextKind
import kotlin.time.Instant

class FeedComposerStatePreviewParam : PreviewParameterProvider<FeedComposerState> {
    override val values = sequenceOf(
        aFeedComposerState(text = ""),
        aFeedComposerState(text = "First frost this morning. The kale is fine."),
        aFeedComposerState(text = "a".repeat(4_499)),
        aFeedComposerState(text = "a".repeat(4_501)),
        aFeedComposerState(text = "a".repeat(5_001)),
        aFeedComposerState(text = "Hello", notice = FeedComposerNotice.DailyCap(30)),
        aFeedComposerState(text = "Hello", notice = FeedComposerNotice.Suspended(Instant.parse("2026-12-01T10:00:00Z"))),
        aFeedComposerState(text = "Hello", dialog = FeedComposerDialog.ConfirmCancel),
        aFeedComposerState(text = "Hello", dialog = FeedComposerDialog.UpdateRequired),
    )
}

internal fun aFeedComposerState(
    text: String,
    notice: FeedComposerNotice? = null,
    rules: FeedRulesSheetState? = null,
    dialog: FeedComposerDialog? = null,
    isClosing: Boolean = false,
    eventSink: (FeedComposerEvent) -> Unit = {},
): FeedComposerState {
    val length = FeedText.length(text)
    return FeedComposerState(
        ownUser = MatrixUser(UserId("@mira:spiral.md"), displayName = "Mira"),
        text = text,
        isLoading = false,
        counter = FeedTextKind.Post.counter(length),
        canPost = FeedTextKind.Post.isPostable(length),
        isClosing = isClosing,
        notice = notice,
        rules = rules,
        dialog = dialog,
        eventSink = eventSink,
    )
}
