/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.features.poll.api.pollcontent.PollAnswerItem
import io.element.android.features.poll.api.pollcontent.aPollContentState
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPolls
import io.element.android.features.poll.api.spiral.applying
import io.element.android.features.poll.api.spiral.applyingVote
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.poll.PollAnswer
import org.junit.Test

class SpiralPendingPollsTest {
    private val poll = EventId("\$poll")

    @Test
    fun `a vote stays until its own send went out and the poll shows those answers`() {
        var pending = SpiralPendingPolls().voting(poll, listOf("a"), token = 1)
        // The poll shows the same answers before this vote went out: an older vote's echo, this one still to land
        pending = pending.settled(mapOf(poll to SpiralCountedPoll(setOf("a"), isEnded = false)))
        assertThat(pending[poll]).isEqualTo(SpiralPendingPoll(listOf("a"), isSent = false, isEnding = false))
        // Sent, and the poll already shows it: let go at once
        pending = pending.sent(poll, token = 1)
        assertThat(pending[poll]).isNull()
        assertThat(pending.isEmpty()).isTrue()
    }

    @Test
    fun `a vote sent stays while the poll shows other answers, and goes once it shows them`() {
        var pending = SpiralPendingPolls().voting(poll, listOf("a", "b"), token = 1).sent(poll, token = 1)
        pending = pending.settled(mapOf(poll to SpiralCountedPoll(setOf("a"), isEnded = false)))
        assertThat(pending[poll]?.isSent).isTrue()
        pending = pending.settled(mapOf(poll to SpiralCountedPoll(setOf("b", "a"), isEnded = false)))
        assertThat(pending[poll]).isNull()
    }

    @Test
    fun `a poll that ended lets go of a vote not sent and of its end`() {
        var pending = SpiralPendingPolls().voting(poll, listOf("a"), token = 1)
        pending = pending.ending(poll)!!
        pending = pending.settled(mapOf(poll to SpiralCountedPoll(emptySet(), isEnded = true)))
        assertThat(pending[poll]).isNull()
        assertThat(pending.hasEnded(poll)).isTrue()
    }

    @Test
    fun `an older vote's outcome never touches the newer one`() {
        var pending = SpiralPendingPolls().voting(poll, listOf("a"), token = 1).voting(poll, listOf("b"), token = 2)
        assertThat(pending.isLatest(poll, 1)).isFalse()
        pending = pending.dropped(poll, token = 1).sent(poll, token = 1)
        assertThat(pending[poll]).isEqualTo(SpiralPendingPoll(listOf("b"), isSent = false, isEnding = false))
        pending = pending.dropped(poll, token = 2)
        assertThat(pending[poll]).isNull()
    }

    @Test
    fun `one end at a time`() {
        val ending = SpiralPendingPolls().ending(poll)!!
        assertThat(ending.ending(poll)).isNull()
        assertThat(ending[poll]?.isEnding).isTrue()
        assertThat(ending.endDropped(poll).ending(poll)).isNotNull()
    }

    @Test
    fun `a vote shown moves the counts by the person's own selections`() {
        // b has my vote and one other; a has two others: 4 selections in all
        val items = listOf(anItem("a", votes = 2), anItem("b", votes = 2, isSelected = true), anItem("c", votes = 0))
        val shown = items.applyingVote(listOf("a", "c"), maxSelections = 3u)
        assertThat(shown.map { it.isSelected }).containsExactly(true, false, true).inOrder()
        assertThat(shown.map { it.votesCount }).containsExactly(3, 1, 1).inOrder()
        // One selection gained: 5 in all
        assertThat(shown.map { it.percentage }).containsExactly(0.6f, 0.2f, 0.2f).inOrder()
    }

    @Test
    fun `a second tap on a multi-choice poll builds on the first one shown`() {
        val items = listOf(anItem("a", votes = 0), anItem("b", votes = 0), anItem("c", votes = 0))
        val afterFirst = items.applyingVote(listOf("a"), maxSelections = 2u)
        // What PollContentView sends for a tap on b: the shown selections with b toggled
        val second = afterFirst.map { if (it.answer.id == "b") it.copy(isSelected = !it.isSelected) else it }.filter { it.isSelected }.map { it.answer.id }
        assertThat(second).containsExactly("a", "b").inOrder()
        // At the limit the others can't be picked, the chosen ones can be taken back
        val atLimit = items.applyingVote(second, maxSelections = 2u)
        assertThat(atLimit.map { it.isEnabled }).containsExactly(true, true, false).inOrder()
    }

    @Test
    fun `a single-choice poll moves the person's one selection`() {
        val items = listOf(anItem("a", votes = 1, isSelected = true), anItem("b", votes = 1))
        val shown = items.applyingVote(listOf("b"), maxSelections = 1u)
        assertThat(shown.map { it.votesCount }).containsExactly(0, 2).inOrder()
        assertThat(shown.map { it.isEnabled }).containsExactly(true, true).inOrder()
    }

    private fun anItem(id: String, votes: Int, isSelected: Boolean = false) = PollAnswerItem(
        answer = PollAnswer(id, id),
        isSelected = isSelected,
        isEnabled = true,
        isWinner = false,
        showVotes = true,
        votesCount = votes,
        percentage = 0f,
    )

    @Test
    fun `an end on its way shows on its open poll, which keeps its answers as counted`() {
        val counted = aPollContentState(eventId = poll, isMine = true, isPollEditable = false)
        val shown = counted.applying(SpiralPendingPoll(answerIds = null, isSent = false, isEnding = true))
        assertThat(shown.isEnding).isTrue()
        assertThat(shown.answerItems).isEqualTo(counted.answerItems)
        assertThat(counted.applying(null).isEnding).isFalse()
    }
}
