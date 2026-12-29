/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.api.spiral

import io.element.android.features.poll.api.pollcontent.PollAnswerItem
import io.element.android.features.poll.api.pollcontent.PollContentState
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow

/**
 * A poll's votes and ends, sent directly (1.0.5, the SDK's `spiral_send_poll_response` / `spiral_end_poll`; iOS `PollInteractionHandler`
 * + `SpiralPendingPolls`): never through the room's send queue, where a send encryption refused stayed at the head unseen and every later
 * message of the room waited behind it. One per room, shared by the timeline and the polls list, so a poll's votes go one at a time
 * whichever screen they came from.
 *
 * A direct send has no local echo: [pending] holds what the person did that their poll doesn't count yet, and the screens show it
 * ([applying]) until the poll counts it.
 *
 * Both go out through the room's live timeline, whichever timeline the screen shows: a timeline focused on an event may close while a vote
 * waits for its turn, the sheet or its try again, and the send only needs the room.
 */
interface SpiralPollSends {
    val pending: StateFlow<SpiralPendingPolls>

    /**
     * Votes [answerIds] in [pollStartId]: shown at once, sent once the poll's vote before it returned, and only while it is still the
     * person's latest. A transient failure is tried once more while the poll is open; a verified user's refusal asks the room's resolve
     * sheet; «not now» or a failure takes the choice off the screen, a failure with the existing toast. Returns when it is over.
     */
    suspend fun vote(pollStartId: EventId, answerIds: List<String>)

    /** Ends [pollStartId], unless an end of it is already on its way; otherwise as [vote]. */
    suspend fun end(pollStartId: EventId)

    /** The polls as a screen counts them now: lets go of what they show. */
    fun settle(counted: Map<EventId, SpiralCountedPoll>)
}

/** A poll as its own events count it: the person's answers, and whether it ended. */
data class SpiralCountedPoll(val selectedAnswerIds: Set<String>, val isEnded: Boolean)

/** What the person did in a poll that the poll doesn't count yet. */
data class SpiralPendingPoll(
    /** The answers of their latest vote, while the poll shows others. */
    val answerIds: List<String>?,
    /** That vote went out; it stays until the poll shows it. */
    val isSent: Boolean,
    /** Their end is on its way: the poll can't be ended again. */
    val isEnding: Boolean,
)

/**
 * The person's votes and ends their polls don't count yet, by the poll's start event. A vote is kept until it was sent and its poll shows
 * those very answers, until the poll ends, or until its send fails or is let go at «not now»; an end until its poll ended or the end
 * failed. Before a vote went out, a poll showing the same answers is an older vote's echo, with this one still to land after the vote
 * between them, so it doesn't count.
 */
data class SpiralPendingPolls(
    private val votes: Map<EventId, Vote> = emptyMap(),
    private val ending: Set<EventId> = emptySet(),
    /** The polls as last counted, by any screen of the room. */
    private val counted: Map<EventId, SpiralCountedPoll> = emptyMap(),
) {
    /** A vote of the person's, named by its token. */
    data class Vote(val answerIds: List<String>, val token: Long, val isSent: Boolean = false)

    fun isEmpty() = votes.isEmpty() && ending.isEmpty()

    operator fun get(pollStartId: EventId): SpiralPendingPoll? {
        val vote = votes[pollStartId]
        val isEnding = pollStartId in ending
        if (vote == null && !isEnding) return null
        return SpiralPendingPoll(answerIds = vote?.answerIds, isSent = vote?.isSent ?: false, isEnding = isEnding)
    }

    /** Whether [token] is the latest vote of [pollStartId]. */
    fun isLatest(pollStartId: EventId, token: Long) = votes[pollStartId]?.token == token

    /** Whether [pollStartId] ended, as last counted: unknown is open. */
    fun hasEnded(pollStartId: EventId) = counted[pollStartId]?.isEnded == true

    /** A vote noted, named [token]. */
    fun voting(pollStartId: EventId, answerIds: List<String>, token: Long) = copy(votes = votes + (pollStartId to Vote(answerIds, token)))

    /** The vote [token] went out: let go at once when its poll already shows its answers, else once it does. */
    fun sent(pollStartId: EventId, token: Long): SpiralPendingPolls {
        val vote = votes[pollStartId]?.takeIf { it.token == token } ?: return this
        return copy(votes = votes + (pollStartId to vote.copy(isSent = true))).settled(emptyMap())
    }

    /** The vote [token] was not sent: the poll shows its own count again, unless a newer vote replaced it. */
    fun dropped(pollStartId: EventId, token: Long) = if (isLatest(pollStartId, token)) copy(votes = votes - pollStartId) else this

    /** An end noted; null when one is already on its way. */
    fun ending(pollStartId: EventId): SpiralPendingPolls? = if (pollStartId in ending) null else copy(ending = ending + pollStartId)

    fun endDropped(pollStartId: EventId) = copy(ending = ending - pollStartId)

    /** [newly] counted (merged into what was known), and what the polls now show let go. */
    fun settled(newly: Map<EventId, SpiralCountedPoll>): SpiralPendingPolls {
        val known = counted + newly
        val keptVotes = votes.filter { (pollStartId, vote) ->
            val poll = known[pollStartId] ?: return@filter true
            !poll.isEnded && !(vote.isSent && poll.selectedAnswerIds == vote.answerIds.toSet())
        }
        val keptEnds = ending.filterTo(HashSet()) { known[it]?.isEnded != true }
        return SpiralPendingPolls(keptVotes, keptEnds, known)
    }
}

/**
 * [answerItems] as the person sees them with their vote for [answerIds] not counted yet: those answers selected, their own selections
 * moved in the counts. The total counts selections, not voters, so it moves by as many answers as the vote gained or lost.
 */
fun List<PollAnswerItem>.applyingVote(answerIds: List<String>, maxSelections: ULong): List<PollAnswerItem> {
    val chosen = answerIds.toSet()
    val votes = map { item ->
        val gained = if (item.answer.id in chosen) 1 else 0
        val lost = if (item.isSelected) 1 else 0
        (item.votesCount + gained - lost).coerceAtLeast(0)
    }
    val total = votes.sum()
    val isLimitReached = maxSelections > 1u && chosen.size >= maxSelections.toInt()
    return mapIndexed { index, item ->
        val isSelected = item.answer.id in chosen
        item.copy(
            isSelected = isSelected,
            isEnabled = !isLimitReached || isSelected,
            votesCount = votes[index],
            percentage = if (total > 0) votes[index].toFloat() / total.toFloat() else 0f,
        )
    }
}

/** The person's answers as the poll counts them. */
val List<PollAnswerItem>.selectedAnswerIds: Set<String> get() = filter { it.isSelected }.mapTo(HashSet()) { it.answer.id }

/** [this] poll with [pending]'s vote and end on its way shown, while it is open. */
fun PollContentState.applying(pending: SpiralPendingPoll?): PollContentState {
    if (pending == null || isPollEnded) return this
    val answerIds = pending.answerIds
    return copy(
        answerItems = if (answerIds == null) answerItems else answerItems.applyingVote(answerIds, maxSelections).toImmutableList(),
        isEnding = pending.isEnding,
    )
}
