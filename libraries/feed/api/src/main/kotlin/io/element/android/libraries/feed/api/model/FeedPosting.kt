/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.model

import androidx.compose.runtime.Immutable
import kotlin.time.Instant

/** A post being written, kept on the device until it is posted or discarded. One per account. */
@Immutable
data class FeedDraft(
    val text: String,
    /** One per composer session: a retry, and a draft restored after the app was closed mid-post, replay the same create. */
    val idempotencyKey: String,
)

/** What the composer may offer the person now (`GET /feed/me/standing`). */
@Immutable
data class FeedStanding(
    val rulesVersion: String,
    val rulesAccepted: Boolean,
    /** The daily cap (UTC); `null` when there is none. */
    val postsPerDay: Int?,
    val postsToday: Int,
    val suspendedUntil: Instant?,
    /** `null` when there is none or the server did not say. */
    val commentsPerDay: Int?,
    /** `null` when the server did not say. */
    val commentsToday: Int?,
) {
    val hasReachedDailyCap: Boolean get() = postsPerDay?.let { postsToday >= it } ?: false

    val hasReachedCommentCap: Boolean
        get() = commentsPerDay != null && commentsToday != null && commentsToday >= commentsPerDay

    /** [now] is the caller's: nothing here reads a clock. */
    fun isSuspended(now: Instant): Boolean = suspendedUntil?.let { it > now } ?: false
}
