/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.impl.actions

import com.google.common.truth.Truth.assertThat
import im.vector.app.features.analytics.plan.PollEnd
import im.vector.app.features.analytics.plan.PollVote
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.services.analytics.test.FakeAnalyticsService
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** 1.0.5: a vote or an end is sent directly, so Element's actions count only what went out, a try again that went out once. */
class PollActionsAnalyticsTest {
    @Test
    fun `a vote is counted only when it went out`() = runTest {
        val analytics = FakeAnalyticsService()
        var result: Result<Unit> = Result.failure(SpiralDirectSendException.Transient())
        val timeline = FakeTimeline().apply { sendPollResponseLambda = { _, _ -> result } }
        val sut = DefaultSendPollResponseAction(analytics)

        sut.execute(timeline, AN_EVENT_ID, listOf("1"))
        assertThat(analytics.capturedEvents).isEmpty()
        result = Result.success(Unit)
        sut.execute(timeline, AN_EVENT_ID, listOf("1"))
        assertThat(analytics.capturedEvents).containsExactly(PollVote())
    }

    @Test
    fun `an end is counted only when it went out`() = runTest {
        val analytics = FakeAnalyticsService()
        var result: Result<Unit> = Result.failure(SpiralDirectSendException.Failed())
        val timeline = FakeTimeline().apply { endPollLambda = { _, _ -> result } }
        val sut = DefaultEndPollAction(analytics)

        sut.execute(timeline, AN_EVENT_ID)
        assertThat(analytics.capturedEvents).isEmpty()
        result = Result.success(Unit)
        sut.execute(timeline, AN_EVENT_ID)
        assertThat(analytics.capturedEvents).containsExactly(PollEnd())
    }
}
