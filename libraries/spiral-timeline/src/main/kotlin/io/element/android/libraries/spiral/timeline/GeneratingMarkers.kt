/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

/** The rows that say an agent is making a post (W3 § 12.4). */
object GeneratingMarkers {
    /** A row that is a message is a message bubble: a notice card, a call tile or a fold supersedes nothing. */
    data class Row(val id: String, val senderId: String, val isMessage: Boolean, val isGenerating: Boolean)

    /** Every marker that a later message of its own sender has followed, another marker included. */
    fun obsolete(oldestFirst: List<Row>): Set<String> {
        val senders = mutableSetOf<String>()
        val obsolete = mutableSetOf<String>()
        for (row in oldestFirst.asReversed()) {
            if (row.isGenerating && row.senderId in senders) obsolete += row.id
            if (row.isMessage || row.isGenerating) senders += row.senderId
        }
        return obsolete
    }
}
