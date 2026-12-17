/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.user.MatrixUser

/**
 * The person's link as read and checked: the URL this build makes from its token, and its seats; `appClipUrl` is the same invitation as
 * Apple's App Clip link, in a build whose server has the Clip (SpiralLinks.appClipUrl).
 */
data class InviteLink(val url: String, val used: Int, val maxUses: Int, val appClipUrl: String? = null) {
    val isExhausted: Boolean get() = used >= maxUses
}

/** One seat of the link (iOS `InviteSeat`). */
@Immutable
sealed interface InviteSeat {
    /** Who came by the link; a tap opens their profile. */
    data class Joined(val user: MatrixUser) : InviteSeat

    /** A seat of a link still being read, or a person the link counts whose read is out. */
    data class Loading(val index: Int) : InviteSeat

    /** A seat the link counts that the list of who came doesn't name (mid sign-up, an account since gone, a list that failed). */
    data class Taken(val index: Int) : InviteSeat

    /** The first free seat: a tap shares the link. */
    data object Invite : InviteSeat

    data class Free(val index: Int) : InviteSeat
}

object InviteSeats {
    /** Every link has ten seats (the operator, 2026-10-06): the count drawn while the link is read. */
    const val WHILE_LOADING = 10

    /**
     * The seats in order: who came (at most the link's seats), the people the link counts whose list is still out, the taken seats the
     * list doesn't name, then the free ones, the first of them the way to invite (W5 § 14, iOS `InvitePeopleScreenViewState.seats`).
     *
     * `link`: `null` while it is read (`isLoading`) or after its read failed: then no seats.
     * `isJoinedLoading`: the list of who came is still being read.
     */
    fun seats(link: InviteLink?, joined: List<MatrixUser>, isLoading: Boolean, isJoinedLoading: Boolean): List<InviteSeat> {
        if (link == null) return if (isLoading) List(WHILE_LOADING) { InviteSeat.Loading(it) } else emptyList()
        val seats = mutableListOf<InviteSeat>()
        joined.take(link.maxUses).forEach { seats += InviteSeat.Joined(it) }
        val waiting = if (isJoinedLoading && joined.isEmpty()) link.used.coerceAtMost(link.maxUses) else 0
        repeat(waiting) { seats += InviteSeat.Loading(it) }
        val taken = (link.used - joined.size - waiting).coerceAtLeast(0).coerceAtMost(link.maxUses - seats.size)
        repeat(taken) { seats += InviteSeat.Taken(it) }
        val free = (link.maxUses - seats.size).coerceAtLeast(0)
        repeat(free) { seats += if (it == 0) InviteSeat.Invite else InviteSeat.Free(it) }
        return seats
    }
}
