/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.agents.api

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class OwnerDmRoomTest {
    @Test
    fun `a stage gets half of Message's time left, and the named room 3 seconds at most`() = runTest {
        val deadline = MessageDeadline(testTimeSource.markNow() + messageDeadline)
        assertThat(deadline.stageWait).isEqualTo(7.5.seconds)
        assertThat(deadline.namedRoomWait).isEqualTo(3.seconds)
        advanceTimeBy(10.seconds)
        assertThat(deadline.stageWait).isEqualTo(2.5.seconds)
        assertThat(deadline.namedRoomWait).isEqualTo(2.5.seconds)
        advanceTimeBy(6.seconds)
        assertThat(deadline.stageWait).isEqualTo(Duration.ZERO)
    }

    @Test
    fun `Message's work ends at 15 seconds, and what ended in time is its answer`() = runTest {
        assertThat(withinMessageDeadline(testTimeSource) { "room" }).isEqualTo(WithinDeadline.Done("room"))
        assertThat(withinMessageDeadline(testTimeSource) { awaitCancellation() }).isEqualTo(WithinDeadline.Passed)
        assertThat(currentTime).isEqualTo(15_000)
        assertThat(withinMessageDeadline(testTimeSource) { delay(14_999.milliseconds) }).isEqualTo(WithinDeadline.Done(Unit))
    }
}
