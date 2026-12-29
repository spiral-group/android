/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * One call or ring of this process. [ringEventId] is the notification event of an incoming one. [id] is unique per attempt: the
 * registry mints a new one for every outgoing call and every ring, so an id seen again is a stale session, which is ended.
 */
data class CallRef(val id: String, val sessionId: String, val roomId: String, val ringEventId: String? = null)

data class Slots(
    val ringing: CallRef? = null,
    /** Answered, and its session hasn't registered yet. */
    val accepted: CallRef? = null,
    val active: CallRef? = null,
    val held: CallRef? = null,
    /** Stopped, not torn down yet: over for the app, they never park or swap. */
    val ending: Set<String> = emptySet(),
    /**
     * The ring events of the calls that are stopping, by call id: the [ending] ones and every one an [SlotEffect.End] took
     * out of its slot. A redelivered push of one of them is no new call while its call stops (iOS `CallKitService`,
     * W7 § 8.3). Kept until the call's [SlotEvent.Ended], and never more than [MAX_ENDING_RING_EVENT_IDS], the oldest
     * going first: an answer given up before its session came has no teardown to wait for.
     */
    val endingRingEventIds: Map<String, String> = emptyMap(),
    /**
     * Rings dropped because their room's call is accepted or held here, at most one per room. In a sync race a held peer
     * who hangs up and calls again rings before this device sees them leave; such a ring is offered again once its call
     * is no longer live here, or is a missed call when its ring time is over by then (operator, 2026-11-28, ANDROID-PLAN
     * K2). A kept ring is a ring: what would end, replace or redeliver a showing one does the same to it, and each ends
     * once, rung, missed, silently over, or spent at sign-out. One kept for an accepted call is spent silently when that
     * call registers: the room's call its screen joins is the one the peer rang again for (the iOS session's review,
     * 2026-11-29). It is offered only when the answer is given up before that, and is then a missed call when the room
     * has no call any more. Two more rules hold for it: the person is never shown as
     * declining a ring they didn't see, so a kept ring is never declined; and a room has at most one pending ring, the
     * newest, so a new ring for its room replaces it whatever slot that room's call is in now. One per live call it was
     * kept for, so never more than three.
     */
    val keptRings: List<KeptRing> = emptyList(),
    /**
     * The events of rings that are over: a showing or kept one, whatever its end (declined here, timed out, the caller
     * gone, answered or declined elsewhere, replaced), and the ring of a call that has ended here. A redelivered push of
     * one is nothing, within its ring time or after it (agreed with iOS 2026-12-09, `ring-spend-vectors.json`); the
     * newest [MAX_SPENT_RING_EVENT_IDS] are kept.
     */
    val spentRingEventIds: List<String> = emptyList(),
    /** Calls that have ended here, the newest [MAX_ENDED_CALL_IDS]: a register late for one of them is dropped (S69). */
    val endedCallIds: List<String> = emptyList(),
)

/**
 * A ring dropped for the room of [forCallId], an accepted call ([forAnswer]) or a held one; [expiresAtMs] on the clock of
 * [reduce]'s `atMs`.
 */
data class KeptRing(val call: CallRef, val forCallId: String, val expiresAtMs: Long, val forAnswer: Boolean)

/** When the registry ticks next ([SlotEvent.Tick]): the soonest end of a kept ring's time, or null with none kept. */
val Slots.nextKeptRingExpiryMs: Long? get() = keptRings.minOfOrNull { it.expiresAtMs }

/** More calls than one process stops at once; only a call that never sends its [SlotEvent.Ended] is pushed out by it. */
const val MAX_ENDING_RING_EVENT_IDS = 8

/** More rings than come in the time a push takes to be delivered again. */
const val MAX_SPENT_RING_EVENT_IDS = 8

/** Far more calls than end while a session is still on its way to register (S70 ends nine). */
const val MAX_ENDED_CALL_IDS = 32

enum class RingOver { TIMEOUT, CALLER_GONE, ANSWERED_ELSEWHERE, DECLINED_ELSEWHERE, DECLINED_HERE, REPLACED, GIVEN_UP }

sealed interface SlotEvent {
    data class Ring(val call: CallRef, val remainingMs: Long) : SlotEvent
    data class RingEnded(val id: String, val why: RingOver) : SlotEvent
    data class Answer(val id: String) : SlotEvent

    /** The answered ring's session never came to be. */
    data class AnswerGivenUp(val id: String) : SlotEvent

    /** A session exists for an answered ring ([id] of the ring), or for an outgoing call. [activeCanBeHeld]: not while it rings out. */
    data class Register(val call: CallRef, val activeCanBeHeld: Boolean) : SlotEvent
    data class Swap(val activeCanBeHeld: Boolean = true) : SlotEvent
    data class Stopping(val id: String) : SlotEvent
    data class Ended(val id: String) : SlotEvent
    data object EndAll : SlotEvent

    /**
     * The registry's clock, while a ring is kept (ANDROID-PLAN K3): a kept ring whose time is over is a missed call now,
     * not when its call ends, perhaps an hour later. The registry ticks at [Slots.nextKeptRingExpiryMs].
     */
    data object Tick : SlotEvent
}

sealed interface SlotEffect {
    data class ShowRing(val call: CallRef, val remainingMs: Long) : SlotEffect

    /** Timer, observers, notification, wake lock of this ring. */
    data class ClearRing(val id: String) : SlotEffect
    data class SendDecline(val call: CallRef) : SlotEffect
    data class Missed(val call: CallRef, val duringCall: Boolean) : SlotEffect
    data class Hold(val id: String) : SlotEffect
    data class Resume(val id: String) : SlotEffect
    data class End(val id: String) : SlotEffect
}

/**
 * The process's calls and rings (K1–K3 § 5.3, W7 § 8.3–8.4): one ringing, one answered on its way, one active, one held,
 * and the ones ending. The same rules as iOS's `CallKitService`; pure, its effects are values for the registry to run.
 * [atMs] is when [e] came, on the registry's monotonic clock: the core reads no clock, it only subtracts two of these.
 * [roomHasCall] is whether a ring's room has a call at this moment, as the registry reads it (iOS `roomHasACall`), or
 * null when it can't tell; it is asked only when a ring kept for an answer given up would ring: false makes that ring a
 * missed call, null leaves it to the ring's own watcher ([RingOver.CALLER_GONE]). It has no default: a registry that
 * can't read rooms says so with `{ null }`, rather than dropping the rule by leaving it out.
 */
fun Slots.reduce(e: SlotEvent, atMs: Long, roomHasCall: (CallRef) -> Boolean?): Pair<Slots, List<SlotEffect>> {
    val (next, effects) = step(e, atMs)
    // Every call an End takes out of its slot keeps its ring event until it has ended, whichever rule ended it
    val before = listOfNotNull(ringing, accepted, active, held, (e as? SlotEvent.Register)?.call)
    val ended = effects.filterIsInstance<SlotEffect.End>().mapNotNull { end -> before.firstOrNull { it.id == end.id } }
    val (offered, more) = next.rememberingRings(ended).offeringKeptRings(atMs, roomHasCall)
    return offered to effects + more
}

private fun Slots.step(e: SlotEvent, atMs: Long): Pair<Slots, List<SlotEffect>> = when (e) {
    // A ring under an id is a call of its own from here, whatever ended under that id before
    is SlotEvent.Ring -> copy(endedCallIds = endedCallIds - e.call.id).onRing(e, atMs)
    is SlotEvent.RingEnded -> onRingEnded(e)
    is SlotEvent.Answer -> {
        val ring = ringing
        // A was accepted and hasn't registered: B wins, A is given up without a decline, and A's screen comes down
        // (iOS `giveUpEarlierAccept`). iOS spares a room whose own call that screen would be; an End by id can't hit it.
        val givenUp = accepted?.takeIf { it.id != e.id }?.let { listOf(SlotEffect.End(it.id)) }.orEmpty()
        // An answered ring is a session to come, whatever ended under its id before. Its event is spent as it leaves the ring
        // slot (iOS `emptyTheRingSlot`): a redelivered push of it never rings, however the answer ends, given up included
        if (ring?.id != e.id) {
            this to emptyList()
        } else {
            copy(ringing = null, accepted = ring, endedCallIds = endedCallIds - ring.id).spending(listOf(ring)) to
                listOf(SlotEffect.ClearRing(ring.id)) + givenUp
        }
    }
    is SlotEvent.AnswerGivenUp -> if (accepted?.id != e.id) this to emptyList() else copy(accepted = null).promoteIfActiveIsOver()
    is SlotEvent.Register -> onRegister(e)
    is SlotEvent.Swap -> when {
        active == null || held == null || held.id in ending || active.id in ending -> this to emptyList()
        !e.activeCanBeHeld -> copy(active = held, held = null) to listOf(SlotEffect.End(active.id), SlotEffect.Resume(held.id))
        else -> copy(active = held, held = active) to listOf(SlotEffect.Hold(active.id), SlotEffect.Resume(held.id))
    }
    is SlotEvent.Stopping -> stopping(listOfNotNull(active, held).filter { it.id == e.id }, e.id).promoteIfActiveIsOver()
    is SlotEvent.Ended -> {
        // An answer that stopped before its screen registered ends here too: its accepted slot is free (ANDROID-PLAN K3)
        val wasAccepted = accepted?.id == e.id
        // Only a call that had a session here: its register may still be on its way
        val hadSession = wasAccepted || e.id in ending || e.id == active?.id || e.id == held?.id
        // The ring this call came from is over with it: a redelivered push of it is no new call (iOS's teardown spends it)
        val ringEventId = endingRingEventIds[e.id] ?: listOfNotNull(accepted, active, held).firstOrNull { it.id == e.id }?.ringEventId
        val gone = spendingEvents(listOfNotNull(ringEventId?.takeIf { hadSession })).copy(
            ending = ending - e.id,
            endingRingEventIds = endingRingEventIds - e.id,
            accepted = accepted.takeUnless { wasAccepted },
            endedCallIds = if (hadSession) (endedCallIds - e.id + e.id).takeLast(MAX_ENDED_CALL_IDS) else endedCallIds,
        )
        when (e.id) {
            active?.id -> gone.copy(active = null).promoteIfActiveIsOver()
            held?.id -> gone.copy(held = null) to emptyList()
            else -> if (wasAccepted) gone.promoteIfActiveIsOver() else gone to emptyList()
        }
    }
    // Kept rings past their time are missed calls, their events spent
    SlotEvent.Tick -> {
        val inCall = listOfNotNull(active, held).any { it.id !in ending }
        val over = keptRings.filter { it.expiresAtMs <= atMs }
        copy(keptRings = keptRings - over.toSet()).spending(over.map { it.call }) to over.map { SlotEffect.Missed(it.call, inCall) }
    }
    // Sign-out: the kept rings are over with everything else, their events spent; a showing ring is cleared unspent, harmless as the
    // session goes with it
    SlotEvent.EndAll -> {
        val calls = listOfNotNull(active, held)
        Slots(ending = ending, endingRingEventIds = endingRingEventIds, spentRingEventIds = spentRingEventIds, endedCallIds = endedCallIds)
            .spending(keptRings.map { it.call })
            .stopping(calls, null) to
            listOfNotNull(ringing?.let { SlotEffect.ClearRing(it.id) }, accepted?.let { SlotEffect.End(it.id) }) +
            listOfNotNull(held, active).map { SlotEffect.End(it.id) }
    }
}

/** [calls] stop (and [id], when it is none of them): their ids go to [Slots.ending], the ring events they came from with them. */
private fun Slots.stopping(calls: List<CallRef>, id: String?) = copy(ending = ending + calls.map { it.id } + listOfNotNull(id)).rememberingRings(calls)

/** The ring events [calls] came from join [Slots.endingRingEventIds], which keeps its newest [MAX_ENDING_RING_EVENT_IDS]. */
private fun Slots.rememberingRings(calls: List<CallRef>): Slots {
    val added = calls.mapNotNull { call -> call.ringEventId?.let { call.id to it } }
    if (added.isEmpty()) return this
    val all = endingRingEventIds - added.map { it.first }.toSet() + added
    return copy(endingRingEventIds = all.entries.toList().takeLast(MAX_ENDING_RING_EVENT_IDS).associate { it.key to it.value })
}

private fun Slots.onRing(e: SlotEvent.Ring, atMs: Long): Pair<Slots, List<SlotEffect>> {
    val call = e.call
    if (knowsRingEvent(call.ringEventId)) return this to emptyList()
    val inCall = listOfNotNull(active, held).any { it.id !in ending }
    val expiresAtMs = atMs + minOf(e.remainingMs, MAX_RING_MS)
    // One pending ring per room, the newest: a new ring for a room with a kept ring replaces it, as it would a showing
    // one, whatever slot that room's call is in now (a swap may have made it active). The old one is a missed call. A new
    // ring already over replaces nothing, as with a showing ring: it is a missed call itself.
    keptRings.firstOrNull { it.call.isIn(call) }?.let { old ->
        if (e.remainingMs <= 0) return this to listOf(SlotEffect.Missed(call, inCall))
        val kept = old.copy(call = call, expiresAtMs = expiresAtMs)
        return copy(keptRings = keptRings - old + kept).spending(listOf(old.call)) to listOf(SlotEffect.Missed(old.call, inCall))
    }
    // A ring for the room of a call that is accepted, active or held here doesn't ring (K1–K3 § 5.3). For the active
    // call's room it is that call (S11). For an accepted or held one it may be the peer calling again before this
    // device saw them leave, so it is kept for when that call is over (operator, 2026-11-28).
    val liveHere = live().filter { it.isIn(call) }
    if (liveHere.any { it.id == active?.id }) return this to emptyList()
    liveHere.firstOrNull()?.let { forCall ->
        val kept = KeptRing(call, forCall.id, expiresAtMs, forAnswer = forCall.id == accepted?.id)
        return copy(keptRings = keptRings + kept) to emptyList()
    }
    if (e.remainingMs <= 0) return this to listOf(SlotEffect.Missed(call, inCall))
    // A ring from another room doesn't replace the one ringing (1.0.5, rings-and-clear-posts § A5): it is a missed call at once, and
    // spent, so its push again changes nothing. A new ring for the ringing room still replaces it
    if (ringing != null && !ringing.isIn(call)) return spending(listOf(call)) to listOf(SlotEffect.Missed(call, inCall))
    val replaced = ringing?.let { listOf(SlotEffect.ClearRing(it.id), SlotEffect.Missed(it, inCall)) }.orEmpty()
    return copy(ringing = call).spending(listOfNotNull(ringing)) to
        replaced + SlotEffect.ShowRing(call, remainingMs = minOf(e.remainingMs, MAX_RING_MS))
}

/** The ring events of [calls] (or [added]) join [Slots.spentRingEventIds], which keeps its newest [MAX_SPENT_RING_EVENT_IDS]. */
private fun Slots.spending(calls: List<CallRef>): Slots = spendingEvents(calls.mapNotNull { it.ringEventId })

private fun Slots.spendingEvents(added: List<String>): Slots {
    if (added.isEmpty()) return this
    return copy(spentRingEventIds = (spentRingEventIds - added.toSet() + added).takeLast(MAX_SPENT_RING_EVENT_IDS))
}

/**
 * The kept rings whose call is no longer live here are offered now, the oldest first, at the moment a new ring for their
 * room would ring: still fresh and nothing ringing, it rings; its time over, or another ring showing (one rings at a
 * time, and the one showing stays), it is a missed call. One whose room has another live call by now is that call's
 * and is over silently. One kept for an answer given up is a missed call too when [roomHasCall] reads its room without
 * a call: the peer it would ring is gone.
 */
private fun Slots.offeringKeptRings(atMs: Long, roomHasCall: (CallRef) -> Boolean?): Pair<Slots, List<SlotEffect>> {
    val liveIds = live().map { it.id }.toSet()
    val due = keptRings.filter { it.forCallId !in liveIds }
    if (due.isEmpty()) return this to emptyList()
    return due.fold(copy(keptRings = keptRings - due.toSet()).spending(due.map { it.call }) to emptyList()) { (slots, effects), kept ->
        val (next, more) = slots.offer(kept, atMs, roomHasCall)
        next to effects + more
    }
}

private fun Slots.offer(kept: KeptRing, atMs: Long, roomHasCall: (CallRef) -> Boolean?): Pair<Slots, List<SlotEffect>> {
    val call = kept.call
    if (live().any { it.isIn(call) }) return this to emptyList()
    val inCall = listOfNotNull(active, held).any { it.id !in ending }
    val remainingMs = ringRemainingMs(eventTs = atMs, expirationTs = kept.expiresAtMs)
    val missed = this to listOf(SlotEffect.Missed(call, inCall))
    if (remainingMs <= 0 || ringing != null) return missed
    // Asked last, only when it decides: a held call's kept ring keeps the rule it had, only an answer's is read against
    // the room, and a room without a call means the peer it would ring is gone
    if (kept.forAnswer && roomHasCall(call) == false) return missed
    return copy(ringing = call) to listOf(SlotEffect.ShowRing(call, remainingMs = remainingMs))
}

/** A ring event already here: the ring, a call in a slot, a stopping call (W7 § 8.3), a kept ring or a spent one. */
private fun Slots.knowsRingEvent(eventId: String?): Boolean = eventId != null &&
    (listOfNotNull(ringing, accepted, active, held).any { it.ringEventId == eventId } || eventId in endingRingEventIds.values ||
        keptRings.any { it.call.ringEventId == eventId } || eventId in spentRingEventIds)

/** The accepted, active and held calls that aren't stopping. */
private fun Slots.live(): List<CallRef> = listOfNotNull(accepted, active, held).filter { it.id !in ending }

private fun CallRef.isIn(other: CallRef) = sessionId == other.sessionId && roomId == other.roomId

/**
 * The showing ring [SlotEvent.RingEnded.id] ends, and a kept one of that id with it: the same end, with nothing on screen
 * to clear. Only a ring the person saw can be declined: «declined here» for a kept one is a missed call. Whatever the end,
 * both are spent: a redelivered push of either never rings again.
 */
private fun Slots.onRingEnded(e: SlotEvent.RingEnded): Pair<Slots, List<SlotEffect>> {
    val inCall = listOfNotNull(active, held).any { it.id !in ending }
    fun over(ring: CallRef, shown: Boolean) = when (e.why) {
        RingOver.TIMEOUT, RingOver.CALLER_GONE, RingOver.REPLACED -> listOf(SlotEffect.Missed(ring, inCall))
        RingOver.DECLINED_HERE -> listOf(if (shown) SlotEffect.SendDecline(ring) else SlotEffect.Missed(ring, inCall))
        RingOver.ANSWERED_ELSEWHERE, RingOver.DECLINED_ELSEWHERE, RingOver.GIVEN_UP -> emptyList()
    }
    val showing = ringing?.takeIf { it.id == e.id }
    val kept = keptRings.filter { it.call.id == e.id }
    val next = copy(ringing = if (showing != null) null else ringing, keptRings = keptRings - kept.toSet())
        .spending(listOfNotNull(showing) + kept.map { it.call })
    return next to showing?.let { listOf(SlotEffect.ClearRing(it.id)) + over(it, shown = true) }.orEmpty() + kept.flatMap { over(it.call, shown = false) }
}

private fun Slots.onRegister(e: SlotEvent.Register): Pair<Slots, List<SlotEffect>> {
    // A register late for a call that stopped meanwhile never takes a slot (ANDROID-PLAN K3, review 2026-11-29); its own
    // teardown is under way. One for a call that has ended is a stale session, or an id used twice: it is ended (S69-S71)
    if (e.call.id in ending) return this to emptyList()
    if (e.call.id in endedCallIds) return this to listOf(SlotEffect.End(e.call.id))
    // A session registering twice is still the one call: nothing it holds is ended.
    if (e.call.id == active?.id || e.call.id == held?.id) return this to emptyList()
    val isAnswer = accepted?.id == e.call.id
    // Another ring was answered since: this one was given up.
    if (!isAnswer && e.call.ringEventId != null) return this to listOf(SlotEffect.End(e.call.id))
    val effects = mutableListOf<SlotEffect>()
    var next = this
    if (isAnswer) {
        // The screen joined the room's call, which is the one the peer rang again for: the rings kept for this answer
        // are that call, and are spent without a word
        val answered = keptRings.filter { it.forAnswer && it.forCallId == e.call.id }
        next = next.copy(accepted = null, keptRings = keptRings - answered.toSet()).spending(answered.map { it.call })
    } else {
        // An outgoing call: a ring in its room is adopted, a ring elsewhere is declined. An accepted one is kept. A kept
        // ring in its room is adopted silently; one elsewhere was never seen, so it is never declined: it stays with
        // its call until that call is no longer live.
        // Either way the ring leaves its slot spent (iOS `clearIncomingCallState`): a redelivered push of it never rings over the call
        ringing?.let { ring ->
            effects += SlotEffect.ClearRing(ring.id)
            if (!ring.isIn(e.call)) effects += SlotEffect.SendDecline(ring)
            next = next.copy(ringing = null).spending(listOf(ring))
        }
        val adopted = keptRings.filter { it.call.isIn(e.call) }
        next = next.copy(keptRings = keptRings - adopted.toSet()).spending(adopted.map { it.call })
    }
    val live = next.active?.takeIf { it.id !in next.ending }
    when {
        live == null -> next = next.copy(active = e.call)
        isAnswer && e.activeCanBeHeld -> {
            next.held?.let { effects += SlotEffect.End(it.id) }
            effects += SlotEffect.Hold(live.id)
            next = next.copy(active = e.call, held = live)
        }
        isAnswer -> {
            effects += SlotEffect.End(live.id)
            next = next.copy(active = e.call)
        }
        else -> {
            listOfNotNull(next.held, live).forEach { effects += SlotEffect.End(it.id) }
            next = next.copy(active = e.call, held = null)
        }
    }
    return next to effects
}

private fun Slots.promoteIfActiveIsOver(): Pair<Slots, List<SlotEffect>> {
    val parked = held
    return when {
        active != null && active.id !in ending -> this to emptyList()
        parked == null || parked.id in ending -> copy(active = null) to emptyList()
        // An answer on its way takes the slot; resuming the held call for a moment would open its microphone.
        accepted != null -> copy(active = null) to emptyList()
        else -> copy(active = parked, held = null) to listOf(SlotEffect.Resume(parked.id))
    }
}
