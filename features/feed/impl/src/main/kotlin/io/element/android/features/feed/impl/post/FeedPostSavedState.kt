/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import com.bumble.appyx.core.state.SavedStateMap

private const val KEY_DELETING = "spiral.feed.post.deleting"
private const val KEY_RULES_ACCEPTED = "spiral.feed.post.rulesAccepted"

/**
 * What of a post's page comes back after the activity is recreated or the process is killed: that its delete was on its way, and
 * that the rules were agreed to on it. The rest is read again or is the session's.
 */
data class FeedPostSavedState(
    /** A rebuilt page takes the delete's answer (FeedPostDeletes): it closes, or says why not. */
    val isDeleting: Boolean,
    /** A later refusal for the rules is a pause on the server's side, not the sheet again. */
    val hasAcceptedRules: Boolean,
) {
    fun save(map: MutableMap<String, Any?>) {
        map[KEY_DELETING] = isDeleting
        map[KEY_RULES_ACCEPTED] = hasAcceptedRules
    }

    companion object {
        /** A page opened afresh. */
        val NEW = FeedPostSavedState(isDeleting = false, hasAcceptedRules = false)

        fun restore(map: SavedStateMap?) = FeedPostSavedState(
            isDeleting = map?.get(KEY_DELETING) == true,
            hasAcceptedRules = map?.get(KEY_RULES_ACCEPTED) == true,
        )
    }
}
