/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.polls

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemPollContent
import io.element.android.features.poll.api.pollcontent.PollAnswerItem
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPolls
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.poll.PollAnswer
import org.junit.Test

class SpiralTimelinePollsTest {
    private val poll = EventId("\$anEventId")

    private fun aPoll(isEnded: Boolean = false, selected: String? = null) = aTimelineItemEvent(
        content = aTimelineItemPollContent(
            answerItems = listOf("a", "b").map { id ->
                PollAnswerItem(
                    answer = PollAnswer(id, id),
                    isSelected = id == selected,
                    isEnabled = true,
                    isWinner = false,
                    showVotes = true,
                    votesCount = 1,
                    percentage = 0.5f,
                )
            },
            isEnded = isEnded,
        ),
    )

    private val TimelineItem.poll get() = (this as TimelineItem.Event).content as TimelineItemPollContent

    @Test
    fun `a vote not counted yet is shown in its open poll, the person's own selection moved`() {
        val items = listOf(aTimelineItemEvent(), aPoll(selected = "a"))
        val shown = items.applying(SpiralPendingPolls().voting(poll, listOf("b"), token = 1))
        assertThat(shown[0]).isSameInstanceAs(items[0])
        assertThat(shown[1].poll.answerItems.map { it.isSelected }).containsExactly(false, true).inOrder()
        assertThat(shown[1].poll.answerItems.map { it.votesCount }).containsExactly(0, 2).inOrder()
    }

    @Test
    fun `an ended poll shows its own count`() {
        val items = listOf(aPoll(isEnded = true))
        assertThat(items.applying(SpiralPendingPolls().voting(poll, listOf("b"), token = 1))).isEqualTo(items)
    }

    @Test
    fun `the polls are counted as their own events count them`() {
        assertThat(listOf(aTimelineItemEvent(), aPoll(selected = "a")).countedPolls())
            .isEqualTo(mapOf(poll to SpiralCountedPoll(setOf("a"), isEnded = false)))
    }

    @Test
    fun `an end on its way shows on its poll, which keeps its answers as counted`() {
        val shown = listOf(aPoll(selected = "a")).applying(SpiralPendingPolls().ending(poll)!!)
        assertThat(shown.single().poll.isEnding).isTrue()
        assertThat(shown.single().poll.answerItems.map { it.isSelected }).containsExactly(true, false).inOrder()
    }
}
