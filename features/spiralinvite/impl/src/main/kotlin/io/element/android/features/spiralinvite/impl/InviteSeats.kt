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
 * Apple's App Clip link, in a build whose server has the Clip (SpiralLinks.appClipUrl). `isUnlimited`: it takes any number of people, and
 * [maxUses] says nothing.
 */
data class InviteLink(
    val url: String,
    val used: Int,
    val maxUses: Int,
    val appClipUrl: String? = null,
    val isUnlimited: Boolean = false,
) {
    val isExhausted: Boolean get() = !isUnlimited && used >= maxUses

    /** How many of who came the screen shows. */
    val faces: Int get() = if (isUnlimited) InviteSeats.NEWEST else maxUses
}

/** How many came by an unlimited link: the one number of its screen, never the link's own count of seats. */
@Immutable
sealed interface InvitedCount {
    /** [hasPeople]: the link's seats say that somebody came, so the way to all of them has its place already. */
    data class Reading(val hasPeople: Boolean) : InvitedCount

    data class Known(val total: Int) : InvitedCount

    /** The list couldn't be read, which says nothing of how many came. */
    data object Failed : InvitedCount
}

/** What an unlimited link's screen shows was read before, and couldn't be read again: said beside it, with Retry. */
enum class Outdated {
    Failed,

    /** Retry was tapped: the words' place is kept. */
    Reading,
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

    /** An unlimited link shows this many of who came beside the way to invite: with it, as many circles as a link of ten seats. */
    const val NEWEST = 9

    /**
     * The seats in order: who came (at most the link's seats), the people the link counts whose list is still out, the taken seats the
     * list doesn't name, then the free ones, the first of them the way to invite (W5 § 14, iOS `InvitePeopleScreenViewState.seats`).
     * A limit put back after many came leaves a link of as many seats as people: everybody the list names is there, and whoever has no
     * name fills no more than the usual ten places.
     *
     * `link`: `null` while it is read (`isLoading`) or after its read failed: then no seats.
     * `isJoinedLoading`: the list of who came is still being read.
     */
    fun seats(link: InviteLink?, joined: List<MatrixUser>, isLoading: Boolean, isJoinedLoading: Boolean): List<InviteSeat> {
        if (link == null) return if (isLoading) List(WHILE_LOADING) { InviteSeat.Loading(it) } else emptyList()
        val seats = mutableListOf<InviteSeat>()
        joined.take(link.maxUses).forEach { seats += InviteSeat.Joined(it) }
        val used = link.used.coerceAtMost(link.maxUses)
        val nameless = used.coerceAtMost(WHILE_LOADING)
        val waiting = if (isJoinedLoading && joined.isEmpty()) nameless else 0
        repeat(waiting) { seats += InviteSeat.Loading(it) }
        val taken = (nameless - seats.size).coerceAtLeast(0)
        repeat(taken) { seats += InviteSeat.Taken(it) }
        val free = link.maxUses - maxOf(used, seats.size)
        repeat(free) { seats += if (it == 0) InviteSeat.Invite else InviteSeat.Free(it) }
        return seats
    }

    /**
     * An unlimited link: the way to invite, then the newest people, and nothing for who isn't there.
     *
     * `newest`: `null` while it isn't known who came. A `null` in it is a person whose profile is out. `used`: how many circles to hold a
     * place for meanwhile; it is never shown.
     */
    fun unlimited(used: Int, newest: List<MatrixUser?>?): List<InviteSeat> {
        val people = newest?.take(NEWEST) ?: List(used.coerceIn(0, NEWEST)) { null }
        return listOf(InviteSeat.Invite) + people.mapIndexed { index, user -> user?.let(InviteSeat::Joined) ?: InviteSeat.Loading(index) }
    }
}
