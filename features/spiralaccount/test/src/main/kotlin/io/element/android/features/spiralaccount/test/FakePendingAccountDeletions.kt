/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.test

import io.element.android.features.spiralaccount.api.PendingAccountDeletions

class FakePendingAccountDeletions(vararg pending: String) : PendingAccountDeletions {
    /** userId → mark. */
    val marks = pending.associateWith { "mark-0" }.toMutableMap()
    val pending: Set<String> get() = marks.keys
    val events = mutableListOf<String>()
    private var next = 1

    override suspend fun pendingMark(userId: String) = marks[userId]

    override suspend fun mark(userId: String): String {
        events += "mark"
        return "mark-${next++}".also { marks[userId] = it }
    }

    override suspend fun clear(userId: String) {
        events += "clear"
        marks -= userId
    }

    override suspend fun clearMark(userId: String, mark: String) {
        events += "clear $mark"
        if (marks[userId] == mark) marks -= userId
    }
}
