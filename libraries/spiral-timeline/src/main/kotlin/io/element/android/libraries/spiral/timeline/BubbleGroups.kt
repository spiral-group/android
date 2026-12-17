/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlin.time.Duration.Companion.minutes

/** A row as grouping sees it. Its time is in milliseconds. */
data class GroupRow(
    val id: String,
    val senderId: String,
    val timestamp: Long,
    val hasReactions: Boolean,
    val kind: Kind,
) {
    enum class Kind {
        Bubble,

        /** A fold, a state row, a notice card, a call tile or a virtual row: alone, and what is on either side of it apart. */
        Other,
    }
}

enum class GroupPosition { Single, First, Middle, Last }

/** Which bubbles stand together (W3 § 5). Over the rows that are drawn: a hidden event between two bubbles keeps none apart. */
object BubbleGroups {
    private val longestGap = 5.minutes.inWholeMilliseconds

    /** One for each row, in the same order. */
    fun positions(oldestFirst: List<GroupRow>): List<GroupPosition> {
        val joinsNext = oldestFirst.zipWithNext(::areTogether)
        return oldestFirst.indices.map { index ->
            val hasEarlier = index > 0 && joinsNext[index - 1]
            val hasLater = index < joinsNext.size && joinsNext[index]
            when {
                hasEarlier && hasLater -> GroupPosition.Middle
                hasEarlier -> GroupPosition.Last
                hasLater -> GroupPosition.First
                else -> GroupPosition.Single
            }
        }
    }

    /** The earlier one's reactions stand between the two. */
    private fun areTogether(earlier: GroupRow, later: GroupRow): Boolean = earlier.kind == GroupRow.Kind.Bubble &&
        later.kind == GroupRow.Kind.Bubble &&
        earlier.senderId == later.senderId &&
        !earlier.hasReactions &&
        later.timestamp - earlier.timestamp < longestGap
}
