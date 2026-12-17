/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostMovesPaused
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralRefusalPromptsTest {
    private val bob = UserId("@bob:server.org")
    private val bobsRoom = FakeBaseRoom(userDisplayNameResult = { Result.success("Bob") })

    @Test
    fun `the refused user is named as the room the send went into knows them`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val target = FakeBaseRoom(roomId = RoomId("!group:server.org"), userDisplayNameResult = { Result.success("Bob in the group") })

        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), target) }
        asked()

        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.ChangedIdentity("Bob in the group"))
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.SendAnyway)
        // Up, busy, while the user is set aside, until the asker is done
        assertThat(prompts.prompt.value?.isResolving).isTrue()
        prompts.finished()
        assertThat(prompts.prompt.value).isNull()
    }

    @Test
    fun `askers take turns on the sheet, the next one starting only after the one before is done`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val log = mutableListOf<String>()
        val firstDone = CompletableDeferred<Unit>()
        launch {
            prompts.alone {
                log += "first in"
                firstDone.await()
                log += "first out"
            }
        }
        launch { prompts.alone { log += "second in" } }
        runCurrent()
        assertThat(log).containsExactly("first in")
        firstDone.complete(Unit)
        runCurrent()
        assertThat(log).containsExactly("first in", "first out", "second in").inOrder()
    }

    @Test
    fun `a refusal the sheet can't name is a question not shown, asked of nobody`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())

        val unnamed = listOf(
            SpiralRawSendException.Other("nope"),
            SpiralRawSendException.InsecureDevices(emptyMap()),
            SpiralRawSendException.IdentityViolations(emptyList()),
        )
        for (refusal in unnamed) {
            assertThat(prompts.ask(refusal, FakeBaseRoom())).isEqualTo(SpiralRefusalAnswer.NotShown)
            assertThat(prompts.prompt.value).isNull()
        }
    }

    @Test
    fun `a question no screen puts up within the deadline is not shown, and goes, a late tap answering nothing`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), bobsRoom) }
        asked()
        assertThat(prompts.prompt.value).isNotNull()

        advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS - 1)
        runCurrent()
        assertThat(answer.isCompleted).isFalse()
        advanceTimeBy(1)
        runCurrent()

        assertThat(answer.isCompleted).isTrue()
        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.NotShown)
        assertThat(prompts.prompt.value).isNull()
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        assertThat(prompts.prompt.value).isNull()
    }

    @Test
    fun `a question on screen waits for the person as long as they take`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), bobsRoom) }
        asked()
        prompts.appeared(prompts.prompt.value!!)

        advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS * 10)
        runCurrent()
        assertThat(answer.isCompleted).isFalse()
        prompts.answer(SpiralRefusalAnswer.NotNow)

        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.NotNow)
    }

    @Test
    fun `the room's screens gone before the question was ever up is not shown, not the person's not now`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), bobsRoom) }
        asked()

        prompts.screenCame()
        prompts.screenWent(isRecreated = false)

        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.NotShown)
        assertThat(prompts.prompt.value).isNull()
    }

    @Test
    fun `the room's screens gone with the question up is not now`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), bobsRoom) }
        asked()
        prompts.screenCame()
        prompts.appeared(prompts.prompt.value!!)

        prompts.screenWent(isRecreated = false)

        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.NotNow)
    }

    private val carol = UserId("@carol:server.org")
    private val both = mapOf(bob to listOf(DeviceId("BOBPAD")), carol to listOf(DeviceId("CAROLPAD")))

    @Test
    fun `a screen of the room going while another still shows the sheet keeps the question, the last one ends it`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        prompts.screenCame()
        prompts.screenCame()
        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), bobsRoom) }
        asked()

        // The room's screen, as a thread opens over it
        prompts.screenWent(isRecreated = false)
        runCurrent()
        assertThat(answer.isCompleted).isFalse()
        assertThat(prompts.prompt.value).isNotNull()

        prompts.screenWent(isRecreated = false)
        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.NotShown)
    }

    @Test
    fun `the last screen gone while an agreed user is set aside ends the asking, the next user not asked`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock(1_000))
        val room = twoMemberRoom(mutableListOf())
        prompts.screenCame()
        val bobAsked = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(bob to listOf(DeviceId("BOBPAD")))), room) }
        settle()
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(bobAsked.await()).isEqualTo(SpiralRefusalAnswer.SendAnyway)

        prompts.screenWent(isRecreated = false)

        assertThat(prompts.prompt.value).isNull()
        assertThat(prompts.isDismissed).isTrue()
        val carolAsked = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(carol to listOf(DeviceId("CAROLPAD")))), room) }
        settle()
        assertThat(carolAsked.await()).isEqualTo(SpiralRefusalAnswer.NotNow)
    }

    @Test
    fun `put up in the very instant the deadline fires, the question waits for the person`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val answer = async { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(bob)), bobsRoom) }
        asked()
        val prompt = prompts.prompt.value!!

        // The deadline's turn is due now, and the sheet puts the question up before it runs
        advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS)
        prompts.appeared(prompt)
        runCurrent()

        assertThat(answer.isCompleted).isFalse()
        assertThat(prompts.prompt.value).isSameInstanceAs(prompt)
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        assertThat(answer.await()).isEqualTo(SpiralRefusalAnswer.SendAnyway)
    }

    @Test
    fun `the next user's question after an agreed one has a deadline of its own`() = runTest {
        val clock = FakeSpiralElapsedClock(1_000)
        val prompts = SpiralRefusalPrompts(clock)
        val room = twoMemberRoom(mutableListOf())
        val bobAsked = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(bob to listOf(DeviceId("BOBPAD")))), room) }
        settle()
        prompts.appeared(prompts.prompt.value!!)
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(bobAsked.await()).isEqualTo(SpiralRefusalAnswer.SendAnyway)

        // Carol takes Bob's place on the sheet, and no screen puts her up
        val carolAsked = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(carol to listOf(DeviceId("CAROLPAD")))), room) }
        settle()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS)
        runCurrent()

        assertThat(carolAsked.await()).isEqualTo(SpiralRefusalAnswer.NotShown)
        assertThat(prompts.prompt.value).isNull()
    }

    @Test
    fun `a question never shown frees the sheet for the asker queued behind it`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock(1_000))
        val room = twoMemberRoom(mutableListOf())
        val first = async { DefaultSpiralPostMovesPaused(room).review(devicesOf(bob, "BOBPAD"), prompts) }
        val second = async { DefaultSpiralPostMovesPaused(room).review(devicesOf(carol, "CAROLPAD"), prompts) }
        settle()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Bob"))

        advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS)
        runCurrent()
        settle()

        assertThat(first.await().isFailure).isTrue()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        prompts.answer(SpiralRefusalAnswer.NotNow)
        settle()
        assertThat(second.await().isSuccess).isTrue()
    }

    @Test
    fun `a double tap on the last user of one asker doesn't answer the next asker's user, until she can be read`() = runTest {
        val clock = FakeSpiralElapsedClock(1_000)
        val prompts = SpiralRefusalPrompts(clock)
        val trusted = mutableListOf<Map<UserId, List<DeviceId>>>()
        val room = twoMemberRoom(trusted)
        // Two refused moves reviewed: Bob's asked first, Carol's queued behind it on the room's sheet
        val first = async { DefaultSpiralPostMovesPaused(room).review(devicesOf(bob, "BOBPAD"), prompts) }
        val second = async { DefaultSpiralPostMovesPaused(room).review(devicesOf(carol, "CAROLPAD"), prompts) }
        settle()

        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(first.await().isSuccess).isTrue()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        // The double tap's second, meant for Bob, lands on Carol's sheet as it comes
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(trusted.map { it.keys }).containsExactly(setOf(bob))

        clock.now += SpiralRefusalPrompts.SWAP_GUARD_MILLIS
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(second.await().isSuccess).isTrue()
        assertThat(trusted.map { it.keys }).containsExactly(setOf(bob), setOf(carol)).inOrder()
    }

    @Test
    fun `two members are asked on one sheet that goes from Bob to Carol, never closing between`() = runTest {
        val clock = FakeSpiralElapsedClock(1_000)
        val prompts = SpiralRefusalPrompts(clock)
        val seen = mutableListOf<VerifiedUserSendFailure?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { prompts.prompt.collect { seen += it?.failure } }
        val trusted = mutableListOf<Map<UserId, List<DeviceId>>>()
        // «Review» on the room's moves line: the path a draft's refused send takes
        val reviewed = async { DefaultSpiralPostMovesPaused(twoMemberRoom(trusted)).review(SpiralRawSendException.InsecureDevices(both), prompts) }
        settle()

        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        clock.now += SpiralRefusalPrompts.SWAP_GUARD_MILLIS
        prompts.answer(SpiralRefusalAnswer.NotNow)
        settle()

        reviewed.await()
        val shown = seen.filterIndexed { index, failure -> index == 0 || failure != seen[index - 1] }
        assertThat(shown).containsExactly(
            null,
            VerifiedUserSendFailure.UnsignedDevice.FromOther("Bob"),
            VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"),
            null,
        ).inOrder()
        // «Not now» at Carol: Bob, agreed to, stays set aside, as Element's sheet does it one user at a time; Carol isn't
        assertThat(trusted.map { it.keys }).containsExactly(setOf(bob))
    }

    @Test
    fun `an answer just after the sheet names Carol is a tap meant for Bob, and doesn't trust Carol's devices`() = runTest {
        val clock = FakeSpiralElapsedClock(1_000)
        val prompts = SpiralRefusalPrompts(clock)
        val trusted = mutableListOf<Map<UserId, List<DeviceId>>>()
        val reviewed = async { DefaultSpiralPostMovesPaused(twoMemberRoom(trusted)).review(SpiralRawSendException.InsecureDevices(both), prompts) }
        settle()

        // A double tap on «send anyway»: the second lands on Carol's sheet as it comes
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        // The second tap isn't Carol's: only Bob, agreed to, is set aside
        assertThat(trusted.map { it.keys }).containsExactly(setOf(bob))

        // Read, then agreed
        clock.now += SpiralRefusalPrompts.SWAP_GUARD_MILLIS
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        reviewed.await()
        assertThat(trusted.map { it.keys }).containsExactly(setOf(bob), setOf(carol)).inOrder()
        assertThat(prompts.prompt.value).isNull()
    }

    @Test
    fun `the sheet dismissed while Bob is set aside ends the asking, and Carol is never asked`() = runTest {
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock(1_000))
        val room = twoMemberRoom(mutableListOf())
        val bobAsked = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(bob to listOf(DeviceId("BOBPAD")))), room) }
        settle()
        prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(bobAsked.await()).isEqualTo(SpiralRefusalAnswer.SendAnyway)
        assertThat(prompts.prompt.value?.isResolving).isTrue()

        // Swiped away, the scrim tapped or Back while the button spins
        prompts.answer(SpiralRefusalAnswer.NotNow)
        assertThat(prompts.prompt.value).isNull()
        val carolAsked = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(carol to listOf(DeviceId("CAROLPAD")))), room) }
        settle()

        assertThat(carolAsked.isCompleted).isTrue()
        assertThat(carolAsked.await()).isEqualTo(SpiralRefusalAnswer.NotNow)
        assertThat(prompts.prompt.value).isNull()
        // The next refusal, after the asker is done, is asked again
        prompts.finished()
        val later = async { prompts.ask(SpiralRawSendException.InsecureDevices(mapOf(carol to listOf(DeviceId("CAROLPAD")))), room) }
        settle()
        assertThat(prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        later.cancel()
    }

    private fun devicesOf(user: UserId, device: String) = SpiralRawSendException.InsecureDevices(mapOf(user to listOf(DeviceId(device))))

    private fun TestScope.twoMemberRoom(trusted: MutableList<Map<UserId, List<DeviceId>>>) = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        userDisplayNameResult = { Result.success(if (it == carol) "Carol" else "Bob") },
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(ignoreDeviceTrustResult = {
                trusted += it
                Result.success(Unit)
            }),
        ),
    )

    /** The question is asked: the user's name read (the fake room's read takes a millisecond), the prompt published. */
    private fun TestScope.asked() {
        advanceTimeBy(1)
        runCurrent()
    }

    /** The room's question runs in the room's scope, background work only a move of the clock runs. */
    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }
}
