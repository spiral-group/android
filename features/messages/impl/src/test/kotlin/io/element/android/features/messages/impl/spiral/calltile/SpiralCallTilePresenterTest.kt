/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.calltile

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRules
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The tile asks Rust (1.0.5): with what the event says, the room as it is now, and once more when a ring stops (iOS's ring timers). */
class SpiralCallTilePresenterTest {
    private val olena = UserId("@olena:spiral.md")
    private val notify = CallNotifyContent(CallIntent.AUDIO, emptyList(), activeMembers = emptyList(), isJoined = false, callStartTsMillis = null)
    private val content = SpiralCallTileContent(notify, sender = A_SESSION_ID, ringTsMillis = 1_000, sendFailed = true)
    private val clock = FakeSystemClock(epochMillisResult = 10_000)

    private val ringing = SpiralCall(
        outcome = SpiralCall.Outcome.Running(startedMillis = null, isGroup = false, isCallerAlone = true, isOwnInCall = true, canJoin = false),
        kind = SpiralCall.Kind.Voice,
        direction = SpiralCall.Direction.Outgoing,
        isMissed = false,
        ringsUntilMillis = 15_000,
    )
    private val cancelled =
        SpiralCall(SpiralCall.Outcome.Cancelled, SpiralCall.Kind.Voice, SpiralCall.Direction.Outgoing, isMissed = false, ringsUntilMillis = null)

    @Test
    fun `the tile asks with the event's facts, me and the room as it is`() = runTest {
        val rules = FakeSpiralCallRules { cancelled }
        val room = FakeBaseRoom(initialRoomInfo = aRoomInfo(isDm = true))
        SpiralCallTilePresenter(content, rules, room, clock).test {
            assertThat(awaitItem()).isEqualTo(SpiralCallTileState(cancelled, isDm = true, isOwnRing = true))
            assertThat(rules.asked).containsExactly(
                FakeSpiralCallRules.Question(A_SESSION_ID, A_SESSION_ID, isDm = true, ringTsMillis = 1_000, sendFailed = true, content = notify)
            )
            // An agent joined: no DM anymore, and Rust is asked again
            room.givenRoomInfo(aRoomInfo(isDm = false))
            assertThat(awaitItem().isDm).isFalse()
            assertThat(rules.asked.last().isDm).isFalse()
        }
    }

    @Test
    fun `a ringing tile asks again just after its ring stops, and only then`() = runTest {
        val answers = ArrayDeque(listOf(ringing, cancelled))
        val rules = FakeSpiralCallRules { answers.removeFirst() }
        val room = FakeBaseRoom(initialRoomInfo = aRoomInfo(isDm = true))
        SpiralCallTilePresenter(content.copy(sender = olena), rules, room, clock).test {
            val first = awaitItem()
            assertThat(first.call).isEqualTo(ringing)
            assertThat(first.isOwnRing).isFalse()
            advanceTimeBy(5_000)
            runCurrent()
            assertThat(rules.asked).hasSize(1)
            advanceTimeBy(1)
            runCurrent()
            assertThat(awaitItem().call).isEqualTo(cancelled)
            assertThat(rules.asked).hasSize(2)
            // A ring that stopped sets no timer
            advanceTimeBy(60_000)
            runCurrent()
            expectNoEvents()
            assertThat(rules.asked).hasSize(2)
        }
    }

    // Someone else's ring too, before the room has its call; nothing else says it became a missed one
    @Test
    fun `someone else's ring still ringing with no call in the room is asked about again when it stops, and is missed then`() = runTest {
        val stillRings = SpiralCall(
            outcome = SpiralCall.Outcome.Ringing,
            kind = SpiralCall.Kind.Voice,
            direction = SpiralCall.Direction.Incoming,
            isMissed = false,
            ringsUntilMillis = 15_000,
        )
        val missed = stillRings.copy(outcome = SpiralCall.Outcome.Ended, isMissed = true, ringsUntilMillis = null)
        val answers = ArrayDeque(listOf(stillRings, missed))
        val rules = FakeSpiralCallRules { answers.removeFirst() }
        SpiralCallTilePresenter(content.copy(sender = olena), rules, FakeBaseRoom(initialRoomInfo = aRoomInfo(isDm = false)), clock).test {
            assertThat(awaitItem().call).isEqualTo(stillRings)
            advanceTimeBy(5_000)
            runCurrent()
            expectNoEvents()
            advanceTimeBy(1)
            runCurrent()
            assertThat(awaitItem().call).isEqualTo(missed)
            advanceTimeBy(60_000)
            runCurrent()
            expectNoEvents()
        }
        assertThat(rules.asked).hasSize(2)
    }

    // Rust answers by the phone's clock: set back while it rings, the same ring still rings, until the same time
    @Test
    fun `a ring still ringing when asked again is asked about once more, at its end or a second later`() = runTest {
        val clock = FakeSystemClock(epochMillisResult = 10_000)
        var answer = ringing
        val rules = FakeSpiralCallRules { answer }
        SpiralCallTilePresenter(content, rules, FakeBaseRoom(initialRoomInfo = aRoomInfo(isDm = true)), clock).test {
            assertThat(awaitItem().call).isEqualTo(ringing)
            // 5 s pass, and the clock was set back by 3
            clock.epochMillisResult = 12_001
            advanceTimeBy(5_002)
            runCurrent()
            assertThat(rules.asked).hasSize(2)
            // The rest of the ring by the new clock, which then stands: a second between questions, no loop
            advanceTimeBy(2_998)
            runCurrent()
            assertThat(rules.asked).hasSize(2)
            clock.epochMillisResult = 15_001
            advanceTimeBy(2)
            runCurrent()
            assertThat(rules.asked).hasSize(3)
            advanceTimeBy(998)
            runCurrent()
            assertThat(rules.asked).hasSize(3)
            answer = cancelled
            advanceTimeBy(3)
            runCurrent()
            assertThat(expectMostRecentItem().call).isEqualTo(cancelled)
            advanceTimeBy(60_000)
            runCurrent()
            assertThat(rules.asked).hasSize(4)
        }
    }

    @Test
    fun `a tile that goes asks nothing more`() = runTest {
        val rules = FakeSpiralCallRules { ringing }
        SpiralCallTilePresenter(content, rules, FakeBaseRoom(initialRoomInfo = aRoomInfo(isDm = true)), clock).test {
            assertThat(awaitItem().call).isEqualTo(ringing)
        }
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(rules.asked).hasSize(1)
    }
}
