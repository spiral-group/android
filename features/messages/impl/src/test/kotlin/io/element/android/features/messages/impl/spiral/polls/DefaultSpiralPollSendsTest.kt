/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.polls

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.spiral.drafts.SpiralRefusalPrompts
import io.element.android.features.poll.api.actions.EndPollAction
import io.element.android.features.poll.api.actions.SendPollResponseAction
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPoll
import io.element.android.features.spiralpost.api.SpiralDirectSendRefusals
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.impl.publish.DefaultSpiralDirectSendRefusals
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultSpiralPollSendsTest {
    private val poll = EventId("\$poll")
    private val snackbars = SnackbarDispatcher()
    private val votes = mutableListOf<List<String>>()
    private val ends = mutableListOf<EventId>()

    // The timelines each vote and end went through, in order
    private val timelines = mutableListOf<Timeline>()
    private val bobsDevices = mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPHONE")))

    // Each answer, in turn: a vote's or an end's send; once used up, sent
    private val voteAnswers = ArrayDeque<suspend () -> Result<Unit>>()
    private val endAnswers = ArrayDeque<suspend () -> Result<Unit>>()

    private val sendPollResponseAction = object : SendPollResponseAction {
        override suspend fun execute(timeline: Timeline, pollStartId: EventId, answerIds: List<String>): Result<Unit> {
            votes += answerIds
            timelines += timeline
            return voteAnswers.removeFirstOrNull()?.invoke() ?: Result.success(Unit)
        }
    }
    private val endPollAction = object : EndPollAction {
        override suspend fun execute(timeline: Timeline, pollStartId: EventId): Result<Unit> {
            ends += pollStartId
            timelines += timeline
            return endAnswers.removeFirstOrNull()?.invoke() ?: Result.success(Unit)
        }
    }

    private fun TestScope.sends(
        sheet: SpiralSendRefusalSheet = SpiralSendRefusalSheet { _, _ -> error("not asked") },
        refusals: SpiralDirectSendRefusals = DefaultSpiralDirectSendRefusals(),
        room: JoinedRoom = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomCoroutineScope = backgroundScope)),
    ) = DefaultSpiralPollSends(
        room = room,
        byRoom = SpiralPollSendsByRoom(),
        sheet = sheet,
        refusals = refusals,
        sendPollResponseAction = sendPollResponseAction,
        endPollAction = endPollAction,
        snackbarDispatcher = snackbars,
    )

    private suspend fun shownMessage(): Int? = snackbars.snackbarMessage.first()?.messageResId

    @Test
    fun `a vote shows at once, and goes once sent and counted`() = runTest {
        val sent = CompletableDeferred<Result<Unit>>()
        voteAnswers += { sent.await() }
        val sut = sends()
        launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        assertThat(sut.pending.value[poll]).isEqualTo(SpiralPendingPoll(listOf("a"), isSent = false, isEnding = false))

        sent.complete(Result.success(Unit))
        runCurrent()
        // Sent, the poll not showing it yet: still shown
        assertThat(sut.pending.value[poll]?.isSent).isTrue()
        sut.settle(mapOf(poll to SpiralCountedPoll(setOf("a"), isEnded = false)))
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(shownMessage()).isNull()
    }

    @Test
    fun `votes on one poll go one at a time, and a vote replaced while it waited is never sent`() = runTest {
        val first = CompletableDeferred<Result<Unit>>()
        voteAnswers += { first.await() }
        val sut = sends()
        launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        launch { sut.vote(poll, listOf("a", "b")) }
        launch { sut.vote(poll, listOf("a", "c")) }
        runCurrent()
        // The second and third wait for the first to return
        assertThat(votes).containsExactly(listOf("a"))
        assertThat(sut.pending.value[poll]?.answerIds).containsExactly("a", "c").inOrder()

        first.complete(Result.success(Unit))
        runCurrent()
        assertThat(votes).containsExactly(listOf("a"), listOf("a", "c")).inOrder()
        assertThat(sut.pending.value[poll]?.isSent).isTrue()
    }

    @Test
    fun `a transient failure is tried once more after 2 s, and counts as sent then`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.Transient()) }
        val sut = sends()
        launch { sut.vote(poll, listOf("a")) }
        advanceTimeBy(1_999)
        assertThat(votes).hasSize(1)
        advanceTimeBy(2)
        assertThat(votes).hasSize(2)
        assertThat(sut.pending.value[poll]?.isSent).isTrue()
        assertThat(shownMessage()).isNull()
    }

    @Test
    fun `a transient failure is tried no more, and says nothing, once a newer vote came`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.Transient()) }
        val sut = sends()
        launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        launch { sut.vote(poll, listOf("b")) }
        advanceTimeBy(5_000)
        assertThat(votes).containsExactly(listOf("a"), listOf("b")).inOrder()
        assertThat(sut.pending.value[poll]?.answerIds).containsExactly("b")
        assertThat(shownMessage()).isNull()
    }

    @Test
    fun `a transient failure is tried no more once the poll ended`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.Transient()) }
        val sut = sends()
        launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        sut.settle(mapOf(poll to SpiralCountedPoll(emptySet(), isEnded = true)))
        advanceTimeBy(5_000)
        assertThat(votes).hasSize(1)
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(shownMessage()).isNull()
    }

    @Test
    fun `a failure takes the choice back, with the toast`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.Failed()) }
        val sut = sends()
        sut.vote(poll, listOf("a"))
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(shownMessage()).isEqualTo(CommonStrings.error_unknown)
    }

    @Test
    fun `a session that isn't verified says so`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.CrossVerificationRequired()) }
        val sut = sends()
        sut.vote(poll, listOf("a"))
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(shownMessage()).isEqualTo(R.string.error_sending_failure_sending_from_unverified_device)
    }

    @Test
    fun `a verified user's refusal asks the room's sheet, and send anyway sends again`() = runTest {
        val devices = mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPHONE")))
        voteAnswers += { Result.failure(SpiralDirectSendException.InsecureDevices(devices)) }
        var asked = 0
        val sut = sends(room = aRoom(), sheet = { _, _ ->
            asked++
            SpiralRefusalAnswer.SendAnyway
        })
        sut.vote(poll, listOf("a"))
        assertThat(asked).isEqualTo(1)
        assertThat(votes).hasSize(2)
        assertThat(sut.pending.value[poll]?.isSent).isTrue()
    }

    @Test
    fun `not now takes the choice back and says nothing`() = runTest {
        val sut = sends(refusals = { _, _, _ -> Result.failure(SpiralSendNotNowException()) })
        sut.vote(poll, listOf("a"))
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(shownMessage()).isNull()
    }

    @Test
    fun `one end at a time, from any screen of the room, and one that failed can be sent again`() = runTest {
        val first = CompletableDeferred<Result<Unit>>()
        endAnswers += { first.await() }
        val byRoom = SpiralPollSendsByRoom()
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomCoroutineScope = backgroundScope))
        fun aScreen() = DefaultSpiralPollSends(
            room = room,
            byRoom = byRoom,
            sheet = { _, _ -> error("not asked") },
            refusals = DefaultSpiralDirectSendRefusals(),
            sendPollResponseAction = sendPollResponseAction,
            endPollAction = endPollAction,
            snackbarDispatcher = snackbars,
        )
        val timelineScreen = aScreen()
        val pollsList = aScreen()
        launch { timelineScreen.end(poll) }
        runCurrent()
        assertThat(pollsList.pending.value[poll]?.isEnding).isTrue()
        // The menu's end and the list's, while one is on its way
        timelineScreen.end(poll)
        pollsList.end(poll)
        assertThat(ends).hasSize(1)

        first.complete(Result.failure(SpiralDirectSendException.Failed()))
        runCurrent()
        assertThat(pollsList.pending.value[poll]).isNull()
        assertThat(shownMessage()).isEqualTo(CommonStrings.error_unknown)
        pollsList.end(poll)
        assertThat(ends).hasSize(2)
        // Sent: on its way until the poll shows it ended
        assertThat(pollsList.pending.value[poll]?.isEnding).isTrue()
        pollsList.settle(mapOf(poll to SpiralCountedPoll(emptySet(), isEnded = true)))
        assertThat(timelineScreen.pending.value[poll]).isNull()
    }

    @Test
    fun `the timeline and the polls list share one poll's votes`() = runTest {
        val first = CompletableDeferred<Result<Unit>>()
        voteAnswers += { first.await() }
        val byRoom = SpiralPollSendsByRoom()
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomCoroutineScope = backgroundScope))
        fun aScreen() = DefaultSpiralPollSends(
            room = room,
            byRoom = byRoom,
            sheet = { _, _ -> error("not asked") },
            refusals = DefaultSpiralDirectSendRefusals(),
            sendPollResponseAction = sendPollResponseAction,
            endPollAction = endPollAction,
            snackbarDispatcher = snackbars,
        )
        val timelineScreen = aScreen()
        val pollsList = aScreen()
        launch { timelineScreen.vote(poll, listOf("a")) }
        runCurrent()
        launch { pollsList.vote(poll, listOf("b")) }
        runCurrent()
        assertThat(votes).containsExactly(listOf("a"))
        assertThat(timelineScreen.pending.value[poll]?.answerIds).containsExactly("b")
        first.complete(Result.success(Unit))
        runCurrent()
        assertThat(votes).containsExactly(listOf("a"), listOf("b")).inOrder()
    }

    @Test
    fun `a vote's failure never touches a newer vote's choice`() = runTest {
        val first = CompletableDeferred<Result<Unit>>()
        voteAnswers += { first.await() }
        val sut = sends()
        launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        launch { sut.vote(poll, listOf("b")) }
        runCurrent()
        first.complete(Result.failure(SpiralDirectSendException.Failed()))
        runCurrent()
        // Failed while no longer the latest: nothing to tell, the newer one is sent
        assertThat(shownMessage()).isNull()
        assertThat(votes).containsExactly(listOf("a"), listOf("b")).inOrder()
        assertThat(sut.pending.value[poll]?.answerIds).containsExactly("b")
    }

    /** A room naming its users, whose devices «send anyway» sets aside. */
    private fun TestScope.aRoom(live: Timeline = FakeTimeline()) = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            userDisplayNameResult = { Result.success("Bob") },
            spiral = FakeSpiralRoom(events = FakeSpiralRoomEvents(ignoreDeviceTrustResult = { Result.success(Unit) })),
        ),
        liveTimeline = live,
        roomCoroutineScope = backgroundScope,
    )

    @Test
    fun `a vote and an end go out through the room's live timeline, which a focused timeline closing doesn't touch`() = runTest {
        val live = FakeTimeline()
        val sut = sends(room = aRoom(live))
        sut.vote(poll, listOf("a"))
        sut.end(poll)
        assertThat(timelines).containsExactly(live, live)
    }

    @Test
    fun `a vote cancelled while the sheet asks takes its choice back, ends there, and leaves the sheet to the next asker`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.InsecureDevices(bobsDevices)) }
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock(1_000))
        val sut = sends(room = aRoom(), sheet = prompts)
        var isPastVote = false
        val voting = launch {
            sut.vote(poll, listOf("a"))
            isPastVote = true
        }
        // The sheet names the user as the room knows them: a read
        advanceTimeBy(100)
        assertThat(prompts.prompt.value).isNotNull()

        voting.cancel()
        runCurrent()
        assertThat(isPastVote).isFalse()
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(prompts.prompt.value).isNull()
        val next = async { prompts.alone { "next" } }
        runCurrent()
        assertThat(next.getCompleted()).isEqualTo("next")
        assertThat(shownMessage()).isNull()
    }

    @Test
    fun `an end cancelled on its way ends there, and can be sent again`() = runTest {
        endAnswers += { awaitCancellation() }
        val sut = sends()
        var isPastEnd = false
        val ending = launch {
            sut.end(poll)
            isPastEnd = true
        }
        runCurrent()
        ending.cancel()
        runCurrent()
        assertThat(isPastEnd).isFalse()
        assertThat(sut.pending.value[poll]).isNull()
        sut.end(poll)
        assertThat(ends).hasSize(2)
    }

    @Test
    fun `a try again refused for a verified user's devices asks the sheet, and send anyway sends it`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.Transient()) }
        voteAnswers += { Result.failure(SpiralDirectSendException.InsecureDevices(bobsDevices)) }
        var asked = 0
        val sut = sends(room = aRoom(), sheet = { _, _ ->
            asked++
            SpiralRefusalAnswer.SendAnyway
        })
        launch { sut.vote(poll, listOf("a")) }
        advanceUntilIdle()
        assertThat(asked).isEqualTo(1)
        assertThat(votes).hasSize(3)
        assertThat(sut.pending.value[poll]?.isSent).isTrue()
    }

    @Test
    fun `a refusal no screen of the room puts up takes the choice back, with the toast`() = runTest {
        voteAnswers += { Result.failure(SpiralDirectSendException.InsecureDevices(bobsDevices)) }
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock(1_000))
        val sut = sends(room = aRoom(), sheet = prompts)
        launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        assertThat(sut.pending.value[poll]?.answerIds).containsExactly("a")

        // The deadline, from the moment the sheet asked (after reading the user's name)
        advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS + 100)
        assertThat(sut.pending.value[poll]).isNull()
        assertThat(votes).hasSize(1)
        assertThat(shownMessage()).isEqualTo(CommonStrings.error_unknown)
    }

    @Test
    fun `an older vote cancelled while it waits leaves the newer vote's choice, which is sent`() = runTest {
        val first = CompletableDeferred<Result<Unit>>()
        voteAnswers += { first.await() }
        val sut = sends()
        val older = launch { sut.vote(poll, listOf("a")) }
        runCurrent()
        launch { sut.vote(poll, listOf("b")) }
        runCurrent()

        older.cancel()
        runCurrent()
        assertThat(sut.pending.value[poll]?.answerIds).containsExactly("b")
        assertThat(votes).containsExactly(listOf("a"), listOf("b")).inOrder()
        assertThat(sut.pending.value[poll]?.isSent).isTrue()
    }
}
