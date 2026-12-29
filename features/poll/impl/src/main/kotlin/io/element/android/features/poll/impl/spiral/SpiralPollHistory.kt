/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPolls
import io.element.android.features.poll.api.spiral.SpiralPollSends
import io.element.android.features.poll.api.spiral.applying
import io.element.android.features.poll.api.spiral.selectedAnswerIds
import io.element.android.features.poll.impl.history.model.PollHistoryItem
import io.element.android.features.poll.impl.history.model.PollHistoryItems
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * The polls list's [items] as the person sees them (1.0.5): their votes not counted yet shown, as in the timeline, and what the polls
 * count now let go of.
 */
@Composable
internal fun SpiralPollSends.shownIn(items: PollHistoryItems): PollHistoryItems {
    val pending by pending.collectAsState()
    LaunchedEffect(items, pending) {
        if (!pending.isEmpty()) settle(items.countedPolls())
    }
    return remember(items, pending) { if (pending.isEmpty()) items else items.applying(pending) }
}

internal fun PollHistoryItems.countedPolls(): Map<EventId, SpiralCountedPoll> = (ongoing + past).mapNotNull { item ->
    item.state.eventId?.let { it to SpiralCountedPoll(item.state.answerItems.selectedAnswerIds, item.state.isPollEnded) }
}.toMap()

internal fun PollHistoryItems.applying(pending: SpiralPendingPolls) = PollHistoryItems(ongoing = ongoing.applying(pending), past = past.applying(pending))

private fun List<PollHistoryItem>.applying(pending: SpiralPendingPolls): ImmutableList<PollHistoryItem> = map { item ->
    val shown = item.state.applying(item.state.eventId?.let { pending[it] })
    if (shown === item.state) item else item.copy(state = shown)
}.toImmutableList()
