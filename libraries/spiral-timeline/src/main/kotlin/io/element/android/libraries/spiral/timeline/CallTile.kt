/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What the SDK says about a call, as it is in the row. Times are in milliseconds. */
data class CallFacts(
    /** Who rang. */
    val sender: String,
    val notificationType: String?,
    val isVoice: Boolean,
    val declinedBy: List<String>,
    val activeMembers: List<String>,
    val isJoined: Boolean,
    val answeredBy: List<String>,
    val answeredTs: Long?,
    /** Someone other than the sender, always. */
    val firstJoinedTs: Long?,
    val ownJoined: Boolean,
    val endedTs: Long?,
)

/** A call in the timeline (W3 § 9). The SDK decides by server time; the app has no ring window of its own. */
sealed interface CallTile {
    data class Running(
        val members: List<String>,
        val isJoined: Boolean,
        /** Null while it still rings: no timer. */
        val startedTs: Long?,
        /** A call in a DM is one with three people in it: an assistant that is only in the room makes it none. */
        val isGroup: Boolean,
        /** Nobody but who rang is in it. */
        val isCallerAlone: Boolean,
    ) : CallTile

    /** A declined call has another title outside a DM. */
    data class Ended(val outcome: CallOutcome, val isOutgoing: Boolean, val isInDm: Boolean) : CallTile {
        val title: Title = when (outcome) {
            is CallOutcome.Declined -> when {
                !isInDm -> Title.Ended
                outcome.isByMe -> Title.DeclinedByMe
                else -> Title.Declined
            }
            CallOutcome.Missed -> Title.Missed
            CallOutcome.Cancelled -> Title.Cancelled
            is CallOutcome.Answered -> if (isOutgoing) Title.Outgoing else Title.Incoming
            is CallOutcome.Group -> Title.Group
            CallOutcome.Unclassified -> Title.Ended
        }

        val icon: Icon = when (outcome) {
            is CallOutcome.Declined -> if (isInDm || outcome.isByMe) Icon.Declined else Icon.Plain
            CallOutcome.Missed -> Icon.Missed
            // The caller missed nothing.
            CallOutcome.Cancelled -> Icon.Outgoing
            is CallOutcome.Answered -> if (isOutgoing) Icon.Outgoing else Icon.Plain
            is CallOutcome.Group, CallOutcome.Unclassified -> Icon.Plain
        }

        /** The only one that is red, and the only one a tap does something on. */
        val canCallBack: Boolean = outcome == CallOutcome.Missed
    }

    enum class Title { Declined, DeclinedByMe, Missed, Cancelled, Outgoing, Incoming, Group, Ended }

    enum class Icon { Declined, Missed, Outgoing, Plain }

    companion object {
        fun resolve(facts: CallFacts, isDm: Boolean, me: String): CallTile {
            val isOutgoing = facts.sender == me
            return when {
                facts.activeMembers.isNotEmpty() -> Running(
                    members = facts.activeMembers,
                    isJoined = facts.isJoined,
                    startedTs = if (isDm) facts.answeredTs ?: facts.firstJoinedTs else facts.firstJoinedTs,
                    isGroup = !isDm || facts.activeMembers.size > 2,
                    isCallerAlone = facts.activeMembers.all { it == facts.sender },
                )
                isDm -> Ended(dmOutcome(facts, isOutgoing, me), isOutgoing, isInDm = true)
                else -> Ended(groupOutcome(facts, isOutgoing, me), isOutgoing, isInDm = false)
            }
        }

        private fun dmOutcome(facts: CallFacts, isOutgoing: Boolean, me: String): CallOutcome = when {
            facts.declinedBy.isNotEmpty() -> CallOutcome.Declined(isByMe = me in facts.declinedBy)
            facts.answeredBy.isNotEmpty() || facts.isJoinedBeforeEnd() -> CallOutcome.Answered(facts.lengthFrom(facts.answeredTs ?: facts.firstJoinedTs))
            facts.notificationType != "ring" -> CallOutcome.Unclassified
            isOutgoing -> CallOutcome.Cancelled
            else -> CallOutcome.Missed
        }

        /** It describes the call, not an answer: no direction. One nobody else joined keeps the decline or the plain ended tile. */
        private fun groupOutcome(facts: CallFacts, isOutgoing: Boolean, me: String): CallOutcome = when {
            facts.firstJoinedTs != null -> CallOutcome.Group(
                length = facts.lengthFrom(facts.firstJoinedTs),
                // The starter's own membership may not be loaded, yet they were in it.
                didIJoin = facts.ownJoined || isOutgoing,
            )
            facts.declinedBy.isEmpty() -> CallOutcome.Unclassified
            else -> CallOutcome.Declined(isByMe = me in facts.declinedBy)
        }

        private fun CallFacts.isJoinedBeforeEnd(): Boolean = firstJoinedTs != null && (endedTs == null || firstJoinedTs < endedTs)

        private fun CallFacts.lengthFrom(startTs: Long?): Duration? =
            if (startTs == null || endedTs == null) null else (endedTs - startTs).coerceAtLeast(0).milliseconds
    }
}

/** How a call ended. Its length doesn't count the ringing; null when an end of it isn't known. */
sealed interface CallOutcome {
    data class Declined(val isByMe: Boolean) : CallOutcome
    data object Missed : CallOutcome
    data object Cancelled : CallOutcome
    data class Answered(val length: Duration?) : CallOutcome
    data class Group(val length: Duration?, val didIJoin: Boolean) : CallOutcome
    data object Unclassified : CallOutcome
}

/**
 * A length as a tile says it: without the units that are zero, fractions cut, hours never rolled into days.
 * All zero is [hours] = [minutes] = null and [seconds] = 0.
 */
data class CallLength(val hours: Long?, val minutes: Int?, val seconds: Int?) {
    companion object {
        fun of(length: Duration): CallLength = length.toComponents { hours, minutes, seconds, _ ->
            CallLength(
                hours = hours.takeIf { it > 0 },
                minutes = minutes.takeIf { it > 0 },
                seconds = seconds.takeIf { it > 0 || hours == 0L && minutes == 0 },
            )
        }
    }
}
