/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.api

/**
 * The accounts whose deletion this device asked for without a definite answer yet (A16-5). Written before `DELETE /me` goes out and
 * cleared on a definite outcome, so that after a process death the app knows a dead session's credentials died with a deletion it
 * started, not with a sign-out somewhere else. Each mark has an id of its own, so that what settles one deletion never clears a newer one.
 */
interface PendingAccountDeletions {
    suspend fun isPending(userId: String): Boolean = pendingMark(userId) != null

    /** The id of [userId]'s mark, or null. */
    suspend fun pendingMark(userId: String): String?

    /** Marks a deletion of [userId], replacing an older mark; returns the new mark's id. */
    suspend fun mark(userId: String): String

    /** Clears [userId]'s mark, whichever it is. */
    suspend fun clear(userId: String)

    /** Clears [userId]'s mark only if it is still [mark]. */
    suspend fun clearMark(userId: String, mark: String)
}
