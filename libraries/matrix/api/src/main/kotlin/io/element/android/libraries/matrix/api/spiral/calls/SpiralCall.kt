/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

/**
 * What a call notification amounts to, from the own user's point of view, as Rust decides it for the chat's call tile
 * (`spiralCallOfContent`) and the room list's row (`Room.spiralLatestCall`) alike (1.0.5). It carries no words: the app says each case in
 * its own, and decides nothing.
 *
 * @property outcome what came of it.
 * @property kind voice or video, as the call was rung.
 * @property direction whether the own user rang.
 * @property isMissed the own user missed it: in a DM the outcome [Outcome.Missed], in a group someone else's ring they neither joined on any
 *   device nor declined, whatever the others did. False while it still rings or runs. Whatever is drawn as missed goes by this, never by
 *   [outcome].
 * @property ringsUntilMillis when the answer turns with no event, in milliseconds since the epoch: set while my own call reads as running
 *   only because its ring still rings, and while the outcome is [Outcome.Ringing]. The tile reads the answer again then.
 */
data class SpiralCall(
    val outcome: Outcome,
    val kind: Kind,
    val direction: Direction,
    val isMissed: Boolean,
    val ringsUntilMillis: Long?,
) {
    /** What happened to the call. Declined, missed, cancelled and answered are a DM's; a group describes the call. */
    sealed interface Outcome {
        /**
         * The room has a call running, and this is its newest notification.
         *
         * @property startedMillis when it really started, for its timer: in a DM the answer, in a group the first join by someone other
         *   than the starter. Null while it still rings.
         * @property isGroup not a DM, or a DM's call with more than two in it, the caller not alone.
         * @property isCallerAlone nobody but who rang is in it, assistants of the own user's server left out: it still rings.
         * @property isOwnInCall the own user is in it.
         * @property canJoin somebody other than the own user is in it, whoever rang: a call to join from a device that isn't in it.
         */
        data class Running(
            val startedMillis: Long?,
            val isGroup: Boolean,
            val isCallerAlone: Boolean,
            val isOwnInCall: Boolean,
            val canJoin: Boolean,
        ) : Outcome

        /**
         * Someone else's ring that still rings before the room has its call here, a DM's or a group's: no length, clock or Join. Once the
         * room has its call it is [Running]; once the ring stops without one, what it came to.
         */
        data object Ringing : Outcome

        /** A DM: someone declined the ring. */
        data class Declined(val isByMe: Boolean) : Outcome

        /** A DM: someone else's ring the own user never answered. */
        data object Missed : Outcome

        /** A DM: the own user's ring nobody answered. */
        data object Cancelled : Outcome

        /** A DM: answered and ended; the length in whole seconds when both ends are known. */
        data class Answered(val lengthSecs: Long?) : Outcome

        /** A group call someone other than the starter joined, ended; the length in whole seconds from that join when both ends are known. */
        data class Group(val lengthSecs: Long?, val isOwnJoined: Boolean) : Outcome

        /** A group call nobody else joined, that someone declined. */
        data class GroupDeclined(val isByMe: Boolean) : Outcome

        /** An ended call the facts say no more about. */
        data object Ended : Outcome
    }

    enum class Kind { Voice, Video }

    /** Who rang: someone else, or the own user. */
    enum class Direction { Incoming, Outgoing }
}
