/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import androidx.core.telecom.CallException
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Android 1.0.1 T1 (§ 2 and the T0 record's corrections): Telecom follows the registry, and what Telecom asks goes back to it. */
class DefaultCallTelecomTest {
    private val platform = FakeTelecomPlatform()
    private val actions = FakeTelecomActions()
    private val listener = FakeTelecomAudioListener()

    private val callLog = FakeTelecomCallLog()

    private fun TestScope.telecom() = DefaultCallTelecom(backgroundScope, { StandardTestDispatcher(testScheduler) }, platform, callLog).apply {
        bind(actions)
        setAudioListener(listener)
    }

    private fun ref(id: String) = CallRef(id, "@me", "!$id", "\$$id")

    private fun control(id: String) = platform.controls.getValue(id)

    /** Call [id] ringing, added to Telecom. */
    private fun TestScope.ringing(telecom: DefaultCallTelecom, id: String, slots: Slots = Slots()) {
        telecom.update(listOf(TelecomStep.AddIncoming(ref(id))), slots.copy(ringing = ref(id)))
        runCurrent()
    }

    /** Call [id] answered here and active. */
    private fun TestScope.active(telecom: DefaultCallTelecom, id: String) {
        ringing(telecom, id)
        telecom.update(listOf(TelecomStep.Answer(id)), Slots(active = ref(id)))
        runCurrent()
    }

    @Test
    fun `a ring is added as an incoming call, and Telecom has it from that step until Telecom is done with it`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        assertThat(platform.added.single()).isEqualTo(TelecomCallAttributes("a", isIncoming = true, isVideo = false))
        assertThat(telecom.holds("a")).isTrue()

        telecom.update(listOf(TelecomStep.Disconnect("a", TelecomEnd.MISSED)), Slots())
        runCurrent()
        assertThat(control("a").asked).containsExactly("disconnect:MISSED")
        assertThat(telecom.holds("a")).isFalse()
    }

    @Test
    fun `a ring answered here is answered in Telecom with its call type`() = runTest {
        val telecom = telecom()
        actions.isVideo = true
        active(telecom, "a")
        assertThat(control("a").asked).containsExactly("answer:video")
    }

    @Test
    fun `Telecom's answer (a headset, a car) answers the ring through the registry, and Telecom isn't asked to answer again`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        control("a").callbacks.onAnswer()
        assertThat(actions.answered).containsExactly("a")
        telecom.update(listOf(TelecomStep.Answer("a")), Slots(accepted = ref("a")))
        runCurrent()
        assertThat(control("a").asked).isEmpty()
    }

    @Test
    fun `Telecom's answer that the registry can't take, or of a ring that isn't ringing, fails in Telecom's lambda`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        actions.answerResult = false
        val refused = async { runCatchingExceptions { control("a").callbacks.onAnswer() } }
        runCurrent()
        assertThat(refused.await().isFailure).isTrue()

        telecom.update(emptyList(), Slots())
        val gone = async { runCatchingExceptions { control("a").callbacks.onAnswer() } }
        runCurrent()
        assertThat(gone.await().isFailure).isTrue()
        assertThat(actions.answered).containsExactly("a")
    }

    @Test
    fun `an outgoing call is dialed, and active once its session connects, once`() = runTest {
        val telecom = telecom()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(active = ref("o")))
        runCurrent()
        assertThat(platform.added.single().isIncoming).isFalse()
        telecom.connected("o")
        telecom.connected("o")
        runCurrent()
        assertThat(control("o").asked).containsExactly("setActive")
    }

    @Test
    fun `Telecom's end of a ring or a call goes to the registry, and Telecom isn't asked to disconnect it again`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        control("a").callbacks.onDisconnect(isRejected = true)
        assertThat(actions.ended).containsExactly("a" to true)
        telecom.update(listOf(TelecomStep.Disconnect("a", TelecomEnd.REJECTED)), Slots())
        runCurrent()
        assertThat(control("a").asked).isEmpty()
    }

    @Test
    fun `Telecom holding the first for a second call of ours is no phone call's hold, the first active again after the second`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("a")))
        runCurrent()
        // Telecom's own hold of our first call while the second is made active (T0; a ring alone holds nothing, API 37)
        control("b").whileActivating = { control("a").callbacks.onSetInactive() }
        telecom.connected("b")
        runCurrent()
        assertThat(listener.systemHolds).isEmpty()

        // The second ends: nothing in Telecom resumes the first, so we do
        telecom.update(listOf(TelecomStep.Disconnect("b", TelecomEnd.LOCAL)), Slots(active = ref("a")))
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio", "setActive").inOrder()
    }

    @Test
    fun `a first call Telecom held while the second is being answered stays held, as the registry holds it`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        ringing(telecom, "b", Slots(active = ref("a")))
        control("b").whileActivating = { control("a").callbacks.onSetInactive() }
        telecom.update(listOf(TelecomStep.Answer("b")), Slots(active = ref("a"), accepted = ref("b")))
        runCurrent()
        telecom.update(listOf(TelecomStep.Hold("a")), Slots(active = ref("b"), held = ref("a")))
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio")
        assertThat(control("b").asked).containsExactly("answer:audio")
        assertThat(listener.systemHolds).isEmpty()
    }

    @Test
    fun `a swap holds one call and makes the other active in Telecom`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        ringing(telecom, "b", Slots(active = ref("a")))
        telecom.update(listOf(TelecomStep.Answer("b"), TelecomStep.Hold("a")), Slots(active = ref("b"), held = ref("a")))
        runCurrent()
        telecom.update(listOf(TelecomStep.Hold("b"), TelecomStep.Resume("a")), Slots(active = ref("a"), held = ref("b")))
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio", "setInactive", "setActive").inOrder()
        assertThat(control("b").asked).containsExactly("answer:audio", "setInactive").inOrder()
    }

    @Test
    fun `a hold with no other call of ours is a phone call's, and ours is active again once the audio says it is over`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        control("a").callbacks.onSetInactive()
        runCurrent()
        assertThat(listener.systemHolds).containsExactly(true)
        // Not resumed while the phone call holds the line
        assertThat(control("a").asked).containsExactly("answer:audio")

        telecom.phoneCallOver()
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio", "setActive").inOrder()
    }

    @Test
    fun `Telecom resuming our call ends the phone call's hold`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        control("a").callbacks.onSetInactive()
        control("a").callbacks.onSetActive()
        runCurrent()
        assertThat(listener.systemHolds).containsExactly(true, false).inOrder()
    }

    @Test
    fun `Telecom making the held call active (a car's swap) asks the registry to resume it`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        ringing(telecom, "b", Slots(active = ref("a")))
        telecom.update(listOf(TelecomStep.Answer("b"), TelecomStep.Hold("a")), Slots(active = ref("b"), held = ref("a")))
        runCurrent()
        control("a").callbacks.onSetActive()
        assertThat(actions.resumed).containsExactly("a")
    }

    @Test
    fun `a resume Telecom refuses leaves the call held, and the next resume asks again`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        telecom.update(listOf(TelecomStep.Hold("a")), Slots(held = ref("a")))
        runCurrent()
        control("a").setActiveResult = false
        telecom.update(listOf(TelecomStep.Resume("a")), Slots(active = ref("a")))
        runCurrent()
        control("a").setActiveResult = true
        telecom.update(listOf(TelecomStep.Hold("a")), Slots(held = ref("a")))
        telecom.update(listOf(TelecomStep.Resume("a")), Slots(active = ref("a")))
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio", "setInactive", "setActive", "setActive").inOrder()
    }

    @Test
    fun `a call Telecom won't take is the app's own, its audio given back`() = runTest {
        val telecom = telecom()
        platform.addFailure = IllegalStateException("binder died")
        ringing(telecom, "a")
        assertThat(listener.lost).containsExactly("a")
        assertThat(telecom.holds("a")).isFalse()
    }

    @Test
    fun `a ring or a call Telecom doesn't permit now (code 5) is the app's own, never a missed call`() = runTest {
        val telecom = telecom()
        platform.addFailure = IllegalStateException("not permitted at present time")
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(active = ref("o")))
        runCurrent()
        assertThat(listener.lost).containsExactly("a", "o").inOrder()
        assertThat(actions.ended).isEmpty()
        assertThat(telecom.holds("a")).isFalse()
        assertThat(telecom.holds("o")).isFalse()
    }

    @Test
    fun `calls are added to Telecom one at a time, the next once Telecom took the first`() = runTest {
        val telecom = telecom()
        val ready = CompletableDeferred<Unit>()
        platform.ready = ready
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(ringing = ref("a"), active = ref("o")))
        runCurrent()
        assertThat(platform.added.map { it.title }).containsExactly("a")
        ready.complete(Unit)
        runCurrent()
        assertThat(platform.added.map { it.title }).containsExactly("a", "o").inOrder()
    }

    // Seen on API 37 (2026-12-23): «Cannot place a call as there is already another call connecting», the system's own dialog over our screen
    @Test
    fun `a call that takes another's place is added once Telecom let that one go, and no later than a bound`() = runTest {
        val telecom = telecom()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("a"))), Slots(active = ref("a")))
        runCurrent()
        // Telecom is slow to let it go: the first end is refused
        control("a").disconnectRefusals = 1
        telecom.update(listOf(TelecomStep.Disconnect("a", TelecomEnd.LOCAL), TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("b"), ending = setOf("a")))
        runCurrent()
        assertThat(control("a").asked).containsExactly("disconnect:LOCAL")
        assertThat(platform.added.map { it.title }).containsExactly("a")
        control("a").over.complete(Unit)
        runCurrent()
        assertThat(platform.added.map { it.title }).containsExactly("a", "b").inOrder()

        control("b").disconnectRefusals = 1
        telecom.update(listOf(TelecomStep.Disconnect("b", TelecomEnd.LOCAL), TelecomStep.AddOutgoing(ref("c"))), Slots(active = ref("c"), ending = setOf("b")))
        advanceTimeBy(1_900)
        assertThat(platform.added).hasSize(2)
        advanceTimeBy(200)
        assertThat(platform.added.last().title).isEqualTo("c")
        assertThat(listener.lost).isEmpty()
    }

    @Test
    fun `an end Telecom refused is asked again with the call's own end, once, and holds no later call back`() = runTest {
        val telecom = telecom()
        val a = TelecomStep.Disconnect("a", TelecomEnd.LOCAL)
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("a"))), Slots(active = ref("a")))
        runCurrent()
        control("a").disconnectRefusals = 1
        telecom.update(listOf(a, TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("b"), ending = setOf("a")))
        runCurrent()
        telecom.update(listOf(a), Slots(active = ref("b")))
        runCurrent()
        assertThat(control("a").asked).containsExactly("disconnect:LOCAL", "disconnect:LOCAL")
        assertThat(telecom.holds("a")).isFalse()
        // Telecom let it go: the new call is added at once, not at its bound
        assertThat(platform.added.map { it.title }).containsExactly("a", "b").inOrder()

        // Taken the first time, it isn't asked again
        val b = TelecomStep.Disconnect("b", TelecomEnd.LOCAL)
        telecom.update(listOf(b, TelecomStep.AddOutgoing(ref("c"))), Slots(active = ref("c"), ending = setOf("b")))
        runCurrent()
        telecom.update(listOf(b), Slots(active = ref("c")))
        runCurrent()
        assertThat(control("b").asked).containsExactly("disconnect:LOCAL")

        // Refused both times, our side lets the copy go: no later call waits for it
        control("c").disconnectRefusals = 2
        val c = TelecomStep.Disconnect("c", TelecomEnd.LOCAL)
        telecom.update(listOf(c), Slots(ending = setOf("c")))
        telecom.update(listOf(c), Slots())
        runCurrent()
        assertThat(control("c").asked).hasSize(2)
        assertThat(control("c").isLetGo).isTrue()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("d"))), Slots(active = ref("d")))
        runCurrent()
        assertThat(platform.added.last().title).isEqualTo("d")
        assertThat(listener.lost).isEmpty()
    }

    @Test
    fun `a call ended once, its end refused, holds the next call back no longer`() = runTest {
        val telecom = telecom()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("a"))), Slots(active = ref("a")))
        runCurrent()
        control("a").disconnectRefusals = 1
        telecom.update(listOf(TelecomStep.Disconnect("a", TelecomEnd.REMOTE)), Slots())
        runCurrent()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("b")))
        runCurrent()
        assertThat(platform.added.last().title).isEqualTo("b")
    }

    @Test
    fun `an answer Telecom refuses (a phone call it can't hold) hands the call's audio back, and Telecom's copy ends quietly`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        control("a").answerResult = false
        telecom.update(listOf(TelecomStep.Answer("a")), Slots(active = ref("a")))
        runCurrent()
        assertThat(listener.lost).containsExactly("a")
        assertThat(telecom.holds("a")).isFalse()
        assertThat(control("a").asked).containsExactly("answer:audio", "disconnect:LOCAL").inOrder()
        // Telecom's word of the end it was asked for goes nowhere: the call goes on as the app's own
        control("a").callbacks.onDisconnect(isRejected = false)
        assertThat(actions.ended).isEmpty()
    }

    @Test
    fun `an outgoing call Telecom won't make active is handed back too`() = runTest {
        val telecom = telecom()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(active = ref("o")))
        runCurrent()
        control("o").setActiveResult = false
        telecom.connected("o")
        runCurrent()
        assertThat(listener.lost).containsExactly("o")
        assertThat(telecom.holds("o")).isFalse()
    }

    @Test
    fun `Telecom holding the first as soon as an outgoing call of ours is added (API 37) is no phone call's hold`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("a")))
        runCurrent()
        control("a").callbacks.onSetInactive()
        runCurrent()
        assertThat(listener.systemHolds).isEmpty()
    }

    @Test
    fun `a SIM call answered while two calls of ours exist, one held, is a phone call's hold`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        ringing(telecom, "b", Slots(active = ref("a")))
        telecom.update(listOf(TelecomStep.Answer("b"), TelecomStep.Hold("a")), Slots(active = ref("b"), held = ref("a")))
        runCurrent()
        // The SIM call is answered: Telecom holds our active call, the other is held already
        control("b").callbacks.onSetInactive()
        runCurrent()
        assertThat(listener.systemHolds).containsExactly(true)
    }

    @Test
    fun `a resume after Telecom's own hold that Telecom refuses (code 4) is asked again`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("a")))
        runCurrent()
        control("b").whileActivating = { control("a").callbacks.onSetInactive() }
        telecom.connected("b")
        runCurrent()
        control("a").setActiveResult = false
        telecom.update(listOf(TelecomStep.Disconnect("b", TelecomEnd.LOCAL)), Slots(active = ref("a")))
        runCurrent()
        assertThat(control("a").asked.count { it == "setActive" }).isEqualTo(1)

        control("a").setActiveResult = true
        advanceTimeBy(1_100)
        runCurrent()
        assertThat(control("a").asked.count { it == "setActive" }).isEqualTo(2)
        advanceTimeBy(5_000)
        assertThat(control("a").asked.count { it == "setActive" }).isEqualTo(2)
    }

    @Test
    fun `a phone without Telecom adds nothing and holds nothing, registered once`() = runTest {
        val telecom = telecom()
        platform.registers = false
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(active = ref("o")))
        runCurrent()
        assertThat(platform.added).isEmpty()
        assertThat(telecom.holds("a")).isFalse()
        assertThat(platform.registrations).isEqualTo(1)
    }

    @Test
    fun `a ring gone before it is described is never added`() = runTest {
        val telecom = telecom()
        actions.describes = { false }
        ringing(telecom, "a")
        assertThat(platform.added).isEmpty()
        assertThat(telecom.holds("a")).isFalse()
        assertThat(listener.lost).isEmpty()
    }

    @Test
    fun `steps that come while Telecom is taking the call are run in order once it has it`() = runTest {
        val telecom = telecom()
        val ready = CompletableDeferred<Unit>()
        platform.ready = ready
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.Answer("a")), Slots(active = ref("a")))
        telecom.update(listOf(TelecomStep.Hold("a")), Slots(held = ref("a")))
        runCurrent()
        assertThat(telecom.holds("a")).isTrue()
        ready.complete(Unit)
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio", "setInactive").inOrder()
    }

    @Test
    fun `steps for a call Telecom doesn't have are nothing`() = runTest {
        val telecom = telecom()
        telecom.update(listOf(TelecomStep.Answer("x"), TelecomStep.Hold("x"), TelecomStep.Disconnect("x", TelecomEnd.LOCAL)), Slots())
        telecom.connected("x")
        telecom.requestEndpoint("x", "k")
        runCurrent()
        assertThat(platform.added).isEmpty()
    }

    // region Hardening before the 1.0.1 tester build (the second check of T1's review fixes)

    @Test
    fun `a hand-back whose end Telecom refuses is asked to end once more a moment later, and Telecom's copy ends`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        control("a").answerResult = false
        control("a").disconnectRefusals = 1
        telecom.update(listOf(TelecomStep.Answer("a")), Slots(active = ref("a")))
        runCurrent()
        // Not back to back: a refusal then gets the same answer
        assertThat(control("a").asked).containsExactly("answer:audio", "disconnect:LOCAL").inOrder()
        advanceTimeBy(501)
        runCurrent()
        assertThat(control("a").asked).containsExactly("answer:audio", "disconnect:LOCAL", "disconnect:LOCAL").inOrder()
        assertThat(control("a").isLetGo).isFalse()
        assertThat(listener.lost).containsExactly("a")
    }

    @Test
    fun `a hand-back whose end Telecom refuses twice is ended at the call's end, and nothing its copy says meanwhile reaches the calls`() =
        runTest {
            val telecom = telecom()
            telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(active = ref("o")))
            runCurrent()
            control("o").setActiveResult = false
            // Refused at the call's end too: our side lets the copy go whatever Telecom answers
            control("o").disconnectRefusals = 3
            telecom.connected("o")
            advanceTimeBy(501)
            runCurrent()
            assertThat(control("o").asked).containsExactly("setActive", "disconnect:LOCAL", "disconnect:LOCAL").inOrder()
            assertThat(control("o").isLetGo).isFalse()
            assertThat(listener.lost).containsExactly("o")

            // The stale copy, held or made active by Telecom: no phone call's hold of the app's own call, no registry resume
            control("o").callbacks.onSetInactive()
            control("o").callbacks.onSetActive()
            runCurrent()
            assertThat(listener.systemHolds).isEmpty()
            assertThat(actions.resumed).isEmpty()
            assertThat(actions.ended).isEmpty()

            // The person hangs up the app's own call: Telecom's copy is asked to end with it, and our side lets it go
            telecom.update(listOf(TelecomStep.Disconnect("o", TelecomEnd.LOCAL)), Slots())
            runCurrent()
            assertThat(control("o").asked.last()).isEqualTo("disconnect:LOCAL")
            assertThat(control("o").asked.count { it == "disconnect:LOCAL" }).isEqualTo(3)
            assertThat(control("o").isLetGo).isTrue()
        }

    @Test
    fun `a hand-back's call ended while its end is waiting to be asked again still has Telecom's copy ended, and let go`() = runTest {
        val telecom = telecom()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(active = ref("o")))
        runCurrent()
        control("o").setActiveResult = false
        control("o").disconnectRefusals = 2
        telecom.connected("o")
        runCurrent()
        // The person hangs up within the wait, and Telecom refuses that end too
        telecom.update(listOf(TelecomStep.Disconnect("o", TelecomEnd.LOCAL)), Slots())
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(control("o").asked.count { it == "disconnect:LOCAL" }).isEqualTo(2)
        assertThat(control("o").isLetGo).isTrue()
    }

    @Test
    fun `an add Telecom never answers ends with Core-Telecom's own timeout, the call the app's own and the next one added`() = runTest {
        val telecom = telecom()
        platform.nextAddNeverAnswered = true
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(ringing = ref("a"), active = ref("o")))
        runCurrent()
        // Waiting its turn behind the add Telecom hasn't answered
        assertThat(platform.added.map { it.title }).containsExactly("a")
        assertThat(listener.lost).isEmpty()

        advanceTimeBy(5_001)
        runCurrent()
        assertThat(listener.lost).containsExactly("a")
        assertThat(platform.added.map { it.title }).containsExactly("a", "o").inOrder()
        assertThat(telecom.holds("o")).isTrue()
    }

    @Test
    fun `a second call while the first is still being added isn't refused by Telecom (code 5), it waits its turn and has Telecom`() = runTest {
        val telecom = telecom()
        platform.refusesWhileAdding = true
        val ready = CompletableDeferred<Unit>()
        platform.ready = ready
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("o"))), Slots(ringing = ref("a"), active = ref("o")))
        runCurrent()
        ready.complete(Unit)
        runCurrent()
        assertThat(listener.lost).isEmpty()
        assertThat(telecom.holds("a")).isTrue()
        assertThat(telecom.holds("o")).isTrue()
    }

    @Test
    fun `Telecom's own code 5 for a ring is the app's own call, never a missed or refused one`() = runTest {
        val telecom = telecom()
        platform.addFailure = CallException(CallException.ERROR_CALL_NOT_PERMITTED_AT_PRESENT_TIME)
        ringing(telecom, "a")
        assertThat(listener.lost).containsExactly("a")
        assertThat(actions.ended).isEmpty()
    }

    @Test
    fun `Telecom holding the first while an outgoing call of ours is still being added is no phone call's hold`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        platform.ready = CompletableDeferred()
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("a")))
        runCurrent()
        control("a").callbacks.onSetInactive()
        runCurrent()
        assertThat(listener.systemHolds).isEmpty()
    }

    @Test
    fun `Telecom holding the first while a ring of ours is still being added is a phone call's hold, as a ring holds nothing`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        platform.ready = CompletableDeferred()
        ringing(telecom, "b", Slots(active = ref("a")))
        control("a").callbacks.onSetInactive()
        runCurrent()
        assertThat(listener.systemHolds).containsExactly(true)
    }

    @Test
    fun `a resume Telecom keeps refusing is asked ten times more, a second apart, and then no more on its own`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        telecom.update(listOf(TelecomStep.AddOutgoing(ref("b"))), Slots(active = ref("a")))
        runCurrent()
        control("b").whileActivating = { control("a").callbacks.onSetInactive() }
        telecom.connected("b")
        runCurrent()
        control("a").setActiveResult = false
        telecom.update(listOf(TelecomStep.Disconnect("b", TelecomEnd.LOCAL)), Slots(active = ref("a")))
        runCurrent()
        assertThat(control("a").asked.count { it == "setActive" }).isEqualTo(1)

        advanceTimeBy(9_500)
        runCurrent()
        assertThat(control("a").asked.count { it == "setActive" }).isEqualTo(10)
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(control("a").asked.count { it == "setActive" }).isEqualTo(11)
    }

    // endregion

    @Test
    fun `the call's endpoints go to the call audio, and its pick is asked of Telecom`() = runTest {
        val telecom = telecom()
        active(telecom, "a")
        val headset = TelecomEndpoint("bt", TelecomEndpoint.Kind.BLUETOOTH, "Buds")
        control("a").endpoints.value = listOf(headset)
        runCurrent()
        assertThat(listener.endpoints.last()).isEqualTo("a" to listOf(headset))
        telecom.requestEndpoint("a", "bt")
        runCurrent()
        assertThat(control("a").asked.last()).isEqualTo("endpoint:bt")
    }

    // T3 (§ 3): the call log's row, and the redial kept once Telecom took the call under its UUID
    @Test
    fun `a call with a row is added with it, and its redial is kept under Telecom's UUID`() = runTest {
        val row = TelecomLogEntry(CallLogRule.NO_NUMBER, "a", null, isGroupCall = true)
        callLog.entry = { row }
        val telecom = telecom()
        ringing(telecom, "a")
        assertThat(platform.added.single().log).isEqualTo(row)
        assertThat(callLog.logged.map { it.first }).containsExactly(control("a").callId)
        assertThat(callLog.logged.single().second.log).isEqualTo(row)
    }

    /** The room has our own ring's event only later: before the call is logged, or after. */
    @Test
    fun `a ring known before its call is logged is kept with it, and one known later is added`() = runTest {
        callLog.entry = { TelecomLogEntry(CallLogRule.NO_NUMBER, "a", null, isGroupCall = false) }
        val book = CompletableDeferred<Unit>()
        callLog.waitFor = book
        val telecom = telecom()
        val (one, two) = SpiralCallQuery(EventId("\$1"), rangMillis = null) to SpiralCallQuery(EventId("\$2"), rangMillis = null)
        ringing(telecom, "a")
        telecom.rang("a", one)
        book.complete(Unit)
        runCurrent()
        assertThat(callLog.logged.single().second.ring).isEqualTo(one)
        assertThat(callLog.rang).isEmpty()
        telecom.rang("a", two)
        telecom.rang("nobody", two)
        runCurrent()
        assertThat(callLog.rang).containsExactly(control("a").callId to two)
    }

    @Test
    fun `a call without a row keeps no redial`() = runTest {
        val telecom = telecom()
        ringing(telecom, "a")
        assertThat(platform.added.single().log).isNull()
        assertThat(callLog.logged).isEmpty()
    }

    @Test
    fun `a row that can't be made leaves the call out of the log, still in Telecom`() = runTest {
        callLog.entry = { error("book") }
        val telecom = telecom()
        ringing(telecom, "a")
        assertThat(telecom.holds("a")).isTrue()
        assertThat(platform.added.single().log).isNull()
        assertThat(callLog.logged).isEmpty()
    }

    @Test
    fun `a ring that ends while its row is being made is never added`() = runTest {
        // The book is slow (the T3 review): the ring is over before Telecom is told of it
        val row = CompletableDeferred<Unit>()
        callLog.waitFor = row
        callLog.entry = { TelecomLogEntry(CallLogRule.NO_NUMBER, "a", null, isGroupCall = false) }
        val telecom = telecom()
        ringing(telecom, "a")
        telecom.update(listOf(TelecomStep.Disconnect("a", TelecomEnd.MISSED)), Slots())
        runCurrent()
        row.complete(Unit)
        runCurrent()
        assertThat(platform.added).isEmpty()
        assertThat(telecom.holds("a")).isFalse()
        assertThat(listener.lost).isEmpty()
        assertThat(callLog.logged).isEmpty()
    }

    @Test
    fun `a call Telecom never takes keeps no redial`() = runTest {
        callLog.entry = { TelecomLogEntry(CallLogRule.NO_NUMBER, "a", null, isGroupCall = false) }
        platform.addFailure = IllegalStateException("code 5")
        val telecom = telecom()
        ringing(telecom, "a")
        assertThat(callLog.logged).isEmpty()
    }
}
