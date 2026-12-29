/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonObject
import org.junit.Test

/** K1–K3 § 5.4: every row of `call-lifecycle-vectors.json`, exactly as written. */
class CallLifecycleVectorsTest {
    private val file = vectors("call-lifecycle-vectors.json")
    private val slotRows = SlotRows(callsOf(file))

    @Test
    fun `the vector file holds the plan's 75 checks, the 44 its reviews added, K3's 8 and § A5's 1`() {
        // The review's 12, the follow-up's 3, the re-offer's 7, its review's 10, its checks' 5, the kept answer's 5 and its
        // review's 2
        val count = listOf("lifecycle", "slots", "ringRemaining").sumOf { file.getValue(it).rows.size }
        assertWithMessage("rows").that(count).isEqualTo(75 + 12 + 3 + 7 + 10 + 5 + 5 + 2 + 4 + 2 + 2 + 1)
    }

    @Test
    fun `every lifecycle row passes`() {
        val failures = file.getValue("lifecycle").rows.mapNotNull { row -> lifecycleFailure(row) }
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }

    @Test
    fun `whom I call may come and go unanswered, and only the ring's time, a hang-up or a refusal ends it`() {
        val ringing = Lifecycle(CallScope.DIRECT).run { runLifecycle(this, listOf(CallEvent.Rang, CallEvent.TransportUp, CallEvent.MediaReady)).first }
        val comesAndGoes = listOf(CallEvent.PartyChanged(CallParty(mayBeHere = true)), CallEvent.PartyChanged(CallParty()))
        val still = runLifecycle(ringing, comesAndGoes).first
        assertThat(still.phase).isEqualTo(CallPhase.RINGING)
        assertThat(still.isOver).isFalse()
        val ends = mapOf(
            CallEvent.TimerFired(CallTimer.RING) to CallEnd.Unanswered,
            CallEvent.HangUp() to CallEnd.UserHungUp,
            CallEvent.PeerDeclined to CallEnd.Declined,
        )
        for ((event, end) in ends) assertThat(runLifecycle(still, listOf(event)).first.stopping).isEqualTo(end)
    }

    @Test
    fun `a call that is over ends whatever it was doing, held, reconnecting or not connected yet`() {
        val over = CallEvent.PartyChanged(CallParty(isAnswered = true, isOver = true))
        val connected = listOf(CallEvent.TransportUp, CallEvent.MediaReady, CallEvent.PartyChanged(CallParty(mayBeHere = true, isAnswered = true)))
        val befores = listOf(
            // Whoever called hung up while I was still connecting: no wait for them then
            emptyList(),
            connected,
            connected + CallEvent.Reconnecting,
            connected + CallEvent.Hold(HoldCause.PHONE_CALL),
        )
        for (before in befores) {
            val (state, effects) = runLifecycle(Lifecycle(CallScope.DIRECT, isAnswer = true), before + over)
            assertWithMessage("$before").that(state.stopping).isEqualTo(CallEnd.RemoteEnded)
            assertWithMessage("$before").that(effects.last()).isEqualTo(CallEffect.TearDown(CallEnd.RemoteEnded))
        }
        assertThat(runLifecycle(Lifecycle(CallScope.GROUP, isAnswer = true), connected + over).first.stopping).isEqualTo(CallEnd.EveryoneLeft)
    }

    @Test
    fun `every slot row passes`() {
        val failures = file.getValue("slots").rows.mapNotNull(slotRows::failure)
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }

    @Test
    fun `every ring time row passes`() {
        for (row in file.getValue("ringRemaining").rows) {
            assertWithMessage(row["name"].text!!)
                .that(ringRemainingMs(row["eventTs"].whole!!, row["expirationTs"].whole!!))
                .isEqualTo(row["outMs"].whole)
        }
    }

    private fun lifecycleStart(row: JsonObject) = Lifecycle(
        scope = CallScope.valueOf(constant(row["scope"].text!!)),
        isAnswer = row["isAnswer"].flag ?: false,
    )

    private fun lifecycleFailure(row: JsonObject): String? {
        val name = row["name"].text!!
        val (state, effects) = lifecycleStart(row).let { runLifecycle(it, callEvents(it, row["events"].texts)) }
        val tokens = effects.map(::token)
        val wrong = buildList {
            row["state"].text?.let { if (label(state) != it) add("state ${label(state)}, want $it") }
            row["timers"]?.let { want ->
                val got = state.timers.map { camel(it.name) }.sorted()
                if (got != want.texts.sorted()) add("timers $got, want ${want.texts}")
            }
            row["last"].text?.let { if (tokens.lastOrNull() != it) add("last ${tokens.lastOrNull()}, want $it") }
            row["first"].text?.let { if (tokens.firstOrNull() != it) add("first ${tokens.firstOrNull()}, want $it") }
            row["only"]?.let { only(it, tokens)?.let(::add) }
        }
        return wrong.takeIf { it.isNotEmpty() }?.let { "$name: ${it.joinToString("; ")} (effects $tokens)" }
    }
}

/** What a slot row says: the slots by their calls. What the reducer keeps beside them is checked by what it does. */
internal data class SlotsView(val ringing: CallRef?, val accepted: CallRef?, val active: CallRef?, val held: CallRef?, val ending: Set<String>)

internal val Slots.view get() = SlotsView(ringing, accepted, active, held, ending)

internal fun runLifecycle(start: Lifecycle, events: List<CallEvent>): Pair<Lifecycle, List<CallEffect>> {
    var state = start
    val effects = mutableListOf<CallEffect>()
    for (event in events) {
        val (next, more) = state.reduce(event)
        state = next
        effects += more
    }
    return state to effects
}

/** [events] all at [atMs]. */
internal fun runSlots(start: Slots, events: List<SlotEvent>, atMs: Long = 0): Pair<Slots, List<SlotEffect>> =
    runTimedSlots(start, events.map { TimedSlotEvent(it, atMs) })

/** A slot event, when it came, and the rooms the registry reads without a call at that moment. */
internal data class TimedSlotEvent(val event: SlotEvent, val atMs: Long, val roomsWithoutCall: Set<String> = emptySet())

/** Each event with when it came. */
internal fun runTimedSlots(start: Slots, events: List<TimedSlotEvent>): Pair<Slots, List<SlotEffect>> {
    var state = start
    val effects = mutableListOf<SlotEffect>()
    for ((event, atMs, roomsWithoutCall) in events) {
        val (next, more) = state.reduce(event, atMs) { call -> if (call.roomId in roomsWithoutCall) false else null }
        state = next
        effects += more
    }
    return state to effects
}

/** The rows' events, with who came and went as Rust answers it for a call like [start]. */
private fun callEvents(start: Lifecycle, tokens: List<String>): List<CallEvent> {
    var isAnswered = false
    return tokens.map { token ->
        val isWith = if (token == "agentPeer") start.scope == CallScope.ASSISTANT else start.scope != CallScope.ASSISTANT
        when (token) {
            "peer", "agentPeer" -> {
                isAnswered = isAnswered || isWith
                CallEvent.PartyChanged(CallParty(mayBeHere = isWith, isAnswered = isAnswered))
            }
            "sfuHuman", "unauthorizedHuman" -> CallEvent.PartyChanged(CallParty(mayBeHere = true, isAnswered = isAnswered))
            // Over only where somebody answered; whom nobody answered went without a word
            "gone" -> CallEvent.PartyChanged(CallParty(isAnswered = isAnswered, isOver = isAnswered))
            else -> callEvent(token)
        }
    }
}

internal fun callEvent(token: String): CallEvent {
    val (head, arg) = token.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
    return when (head) {
        "rang" -> CallEvent.Rang
        "transportUp" -> CallEvent.TransportUp
        "mediaReady" -> CallEvent.MediaReady
        "peerDeclined" -> CallEvent.PeerDeclined
        "timer" -> CallEvent.TimerFired(CallTimer.valueOf(constant(arg!!)))
        "reconnecting" -> CallEvent.Reconnecting
        "reconnected" -> CallEvent.Reconnected
        "transportLost" -> CallEvent.TransportLost
        "rejoinConnected" -> CallEvent.RejoinConnected
        "rejoinFailed" -> CallEvent.RejoinFailed
        "hold" -> CallEvent.Hold(HoldCause.valueOf(constant(arg!!)))
        "unhold" -> CallEvent.Unhold(HoldCause.valueOf(constant(arg!!)))
        "hangUp" -> CallEvent.HangUp(arg?.let(::callEnd) ?: CallEnd.UserHungUp)
        "coreEnded" -> CallEvent.CoreEnded
        "tornDown" -> CallEvent.TornDown
        "startFailed" -> CallEvent.StartFailed(CallFailure.valueOf(constant(arg!!)))
        else -> error("unknown call event $token")
    }
}

private fun callEnd(name: String): CallEnd = when (name) {
    "userHungUp" -> CallEnd.UserHungUp
    "remoteEnded" -> CallEnd.RemoteEnded
    "declined" -> CallEnd.Declined
    "unanswered" -> CallEnd.Unanswered
    "everyoneLeft" -> CallEnd.EveryoneLeft
    "connectionLost" -> CallEnd.ConnectionLost
    else -> error("unknown end $name")
}

/** "peerWait" from PEER_WAIT. */
internal fun camel(constant: String): String =
    constant.lowercase().split('_').mapIndexed { i, w -> if (i == 0) w else w.replaceFirstChar(Char::uppercase) }.joinToString("")

internal fun endLabel(end: CallEnd): String = when (end) {
    is CallEnd.Failed -> "failed(${camel(end.failure.name)})"
    else -> end.javaClass.simpleName.replaceFirstChar(Char::lowercase)
}

internal fun label(l: Lifecycle): String =
    (l.ended ?: l.stopping)?.let { "end:${endLabel(it)}" } ?: if (l.isHeld) "held:${camel(l.phase.name)}" else camel(l.phase.name)

internal fun token(effect: CallEffect): String = when (effect) {
    is CallEffect.Start -> "start:${camel(effect.timer.name)}"
    is CallEffect.Cancel -> "cancel:${camel(effect.timer.name)}"
    is CallEffect.TellHold -> "tellHold:${effect.held}"
    CallEffect.Rejoin -> "rejoin"
    is CallEffect.TearDown -> "tearDown:${endLabel(effect.end)}" + if (effect.quiet) ":quiet" else ""
}

internal fun token(effect: SlotEffect): String = when (effect) {
    is SlotEffect.ShowRing -> "showRing ${effect.call.id} " + effect.remainingMs
    is SlotEffect.ClearRing -> "clearRing ${effect.id}"
    is SlotEffect.SendDecline -> "sendDecline ${effect.call.id}"
    is SlotEffect.Missed -> "missed ${effect.call.id}" + if (effect.duringCall) " duringCall" else ""
    is SlotEffect.Hold -> "hold ${effect.id}"
    is SlotEffect.Resume -> "resume ${effect.id}"
    is SlotEffect.End -> "end ${effect.id}"
}
