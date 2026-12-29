/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import com.bumble.appyx.core.state.SavedStateMap

private const val KEY_DELETING = "spiral.feed.post.deleting"
private const val KEY_RULES_ACCEPTED = "spiral.feed.post.rulesAccepted"
private const val KEY_DRAFT_TEXT = "spiral.feed.post.draftText"
private const val KEY_DRAFT_REPLY_TO = "spiral.feed.post.draftReplyTo"

/**
 * What of a post's page comes back after the activity is recreated or the process is killed: that its delete was on its way,
 * that the rules were agreed to on it, and the comment being written. Saved by the node, so for a page under another one too. The rest
 * is read again or is the session's.
 */
data class FeedPostSavedState(
    /** A rebuilt page takes the delete's answer (FeedPostDeletes): it closes, or says why not. */
    val isDeleting: Boolean,
    /** A later refusal for the rules is a pause on the server's side, not the sheet again. */
    val hasAcceptedRules: Boolean,
    val draft: FeedCommentDraft,
) {
    fun save(map: MutableMap<String, Any?>) {
        map[KEY_DELETING] = isDeleting
        map[KEY_RULES_ACCEPTED] = hasAcceptedRules
        map[KEY_DRAFT_TEXT] = draft.text
        map[KEY_DRAFT_REPLY_TO] = draft.replyToId
    }

    companion object {
        /** A page opened afresh. */
        val NEW = FeedPostSavedState(isDeleting = false, hasAcceptedRules = false, draft = FeedCommentDraft())

        fun restore(map: SavedStateMap?) = FeedPostSavedState(
            isDeleting = map?.get(KEY_DELETING) == true,
            hasAcceptedRules = map?.get(KEY_RULES_ACCEPTED) == true,
            draft = FeedCommentDraft(text = map?.get(KEY_DRAFT_TEXT) as? String ?: "", replyToId = map?.get(KEY_DRAFT_REPLY_TO) as? String),
        )
    }
}
