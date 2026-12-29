/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.compose.runtime.mutableStateMapOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.spiral.PerClientMemory

/** What stands in a post's comment field, and the comment it answers. */
data class FeedCommentDraft(val text: String = "", val replyToId: String? = null)

/**
 * The comments being written, by post: leaving a post's page and coming back finds the words. In memory, for as long as the person is
 * signed in and the app runs; a page in the stack also saves its own (FeedPostSavedState), for a process that dies. Two pages of one post
 * share its draft, so a comment sent on one doesn't stand on the other, ready to be sent again.
 */
class FeedCommentDrafts {
    // A sent comment leaves an empty draft here, not nothing: [restore] tells by it that this process knows better
    private val drafts = mutableStateMapOf<String, FeedCommentDraft>()

    operator fun get(postId: String): FeedCommentDraft = drafts[postId] ?: FeedCommentDraft()

    operator fun set(postId: String, draft: FeedCommentDraft) {
        drafts[postId] = draft
    }

    /** What a rebuilt page had saved: only where this process has nothing of the post yet. */
    fun restore(postId: String, draft: FeedCommentDraft) {
        if (postId !in drafts) drafts[postId] = draft
    }
}

/** Per client and not per session graph, which is made anew with every activity: a change of language or font size keeps the drafts. */
@SingleIn(AppScope::class)
@Inject
class FeedCommentDraftsMemory : PerClientMemory<FeedCommentDrafts>(::FeedCommentDrafts)
