/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.test.spiral

import io.element.android.features.poll.api.actions.EndPollAction
import io.element.android.features.poll.api.actions.SendPollResponseAction
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPolls
import io.element.android.features.poll.api.spiral.SpiralPollSends
import io.element.android.features.poll.test.actions.FakeEndPollAction
import io.element.android.features.poll.test.actions.FakeSendPollResponseAction
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.Timeline
import kotlinx.coroutines.flow.MutableStateFlow

/** Sends through [sendPollResponseAction] and [endPollAction] as they are, into [timeline]; [pending] is the test's. */
class FakeSpiralPollSends(
    private val timeline: Timeline,
    private val sendPollResponseAction: SendPollResponseAction = FakeSendPollResponseAction(),
    private val endPollAction: EndPollAction = FakeEndPollAction(),
    pending: SpiralPendingPolls = SpiralPendingPolls(),
) : SpiralPollSends {
    override val pending = MutableStateFlow(pending)
    val settled = mutableListOf<Map<EventId, SpiralCountedPoll>>()

    override suspend fun vote(pollStartId: EventId, answerIds: List<String>) {
        sendPollResponseAction.execute(timeline, pollStartId, answerIds)
    }

    override suspend fun end(pollStartId: EventId) {
        endPollAction.execute(timeline, pollStartId)
    }

    override fun settle(counted: Map<EventId, SpiralCountedPoll>) {
        settled += counted
    }
}
