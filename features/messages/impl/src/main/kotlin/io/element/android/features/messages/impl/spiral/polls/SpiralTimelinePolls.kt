/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.polls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPolls
import io.element.android.features.poll.api.spiral.SpiralPollSends
import io.element.android.features.poll.api.spiral.applyingVote
import io.element.android.features.poll.api.spiral.selectedAnswerIds
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * The timeline's [items] as the person sees them (1.0.5): their votes not counted yet shown in their polls, and what the polls count now
 * let go of.
 */
@Composable
internal fun SpiralPollSends.shownIn(items: ImmutableList<TimelineItem>): ImmutableList<TimelineItem> {
    val pending by pending.collectAsState()
    LaunchedEffect(items, pending) {
        if (!pending.isEmpty()) settle(items.countedPolls())
    }
    return remember(items, pending) { if (pending.isEmpty()) items else items.applying(pending) }
}

/** The polls among [this], as their own events count them. */
internal fun List<TimelineItem>.countedPolls(): Map<EventId, SpiralCountedPoll> = mapNotNull { item ->
    val content = (item as? TimelineItem.Event)?.content as? TimelineItemPollContent
    content?.eventId?.let { it to SpiralCountedPoll(content.answerItems.selectedAnswerIds, content.isEnded) }
}.toMap()

/** [this] with [pending]'s votes and ends on their way shown in their open polls. */
internal fun List<TimelineItem>.applying(pending: SpiralPendingPolls): ImmutableList<TimelineItem> = map { item ->
    val content = (item as? TimelineItem.Event)?.content as? TimelineItemPollContent ?: return@map item
    val poll = content.eventId?.let { pending[it] }
    if (poll == null || content.isEnded) return@map item
    val answerIds = poll.answerIds
    item.copy(
        content = content.copy(
            answerItems = if (answerIds == null) content.answerItems else content.answerItems.applyingVote(answerIds, content.maxSelections),
            isEnding = poll.isEnding,
        )
    )
}.toImmutableList()
