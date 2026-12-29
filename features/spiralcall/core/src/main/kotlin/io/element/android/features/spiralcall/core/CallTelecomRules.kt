/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * How a Spiral call ends in Telecom (Android 1.0.1 T1, `DESIGNS/android/core-telecom-and-contacts.md` § 2). Telecom's
 * `disconnect` accepts only these four: any other `DisconnectCause` code, `ANSWERED_ELSEWHERE` included, throws
 * `IllegalArgumentException` synchronously (T0 record, row 5).
 */
enum class TelecomEnd { LOCAL, REMOTE, MISSED, REJECTED }

/**
 * A ring that showed and ends without being answered here. Answered on another device of mine is `REMOTE`: the call was
 * taken, on another side, and it isn't a missed call.
 */
val RingOver.telecomEnd: TelecomEnd
    get() = when (this) {
        RingOver.TIMEOUT, RingOver.CALLER_GONE, RingOver.REPLACED -> TelecomEnd.MISSED
        RingOver.DECLINED_HERE, RingOver.DECLINED_ELSEWHERE -> TelecomEnd.REJECTED
        RingOver.ANSWERED_ELSEWHERE -> TelecomEnd.REMOTE
        RingOver.GIVEN_UP -> TelecomEnd.LOCAL
    }

/** A call that had a session here; null: it never got one (an answer given up), which this side ended. */
val CallEnd?.telecomEnd: TelecomEnd
    get() = when (this) {
        CallEnd.RemoteEnded, CallEnd.Declined, CallEnd.Unanswered, CallEnd.EveryoneLeft -> TelecomEnd.REMOTE
        CallEnd.UserHungUp, CallEnd.ConnectionLost, is CallEnd.Failed, null -> TelecomEnd.LOCAL
    }

/** What Telecom is told about the process's calls, in order; each call is known to Telecom by its [CallRef.id]. */
sealed interface TelecomStep {
    val id: String

    /** A ring shows: Telecom rings it as an incoming call. */
    data class AddIncoming(val call: CallRef) : TelecomStep {
        override val id get() = call.id
    }

    /** An outgoing call has its session: Telecom dials it, active once it connects. */
    data class AddOutgoing(val call: CallRef) : TelecomStep {
        override val id get() = call.id
    }

    /** The ring was answered here: Telecom answers it too, unless Telecom asked for the answer itself. */
    data class Answer(override val id: String) : TelecomStep

    data class Hold(override val id: String) : TelecomStep

    data class Resume(override val id: String) : TelecomStep

    data class Disconnect(override val id: String, val end: TelecomEnd) : TelecomStep
}

/**
 * What one step of the slots ([reduce]) tells Telecom: the registry's slots decide, Telecom follows (§ 2). [before] and [after]
 * are the slots around [event], [effects] what it made; [endOf] is how a call with a session ended, read when its [SlotEvent.Ended]
 * comes. Kept rings never reach Telecom: only a ring that shows does. An [SlotEffect.End] is no step: the call's session ends,
 * and its [SlotEvent.Ended] disconnects it with the session's own end. Only a new outgoing call's comes before it: Telecom places no call
 * while another still connects, and says so in a dialog of the system's, so the calls it takes the place of leave Telecom first.
 */
fun telecomSteps(
    event: SlotEvent,
    before: Slots,
    after: Slots,
    effects: List<SlotEffect>,
    endOf: (String) -> CallEnd?,
): List<TelecomStep> {
    val steps = mutableListOf<TelecomStep>()
    // An outgoing call's session took the active slot; an answer's call is the ring Telecom already has
    val outgoing = (event as? SlotEvent.Register)?.call?.takeIf { before.accepted?.id != it.id && after.active?.id == it.id }
    for (effect in effects) {
        when (effect) {
            is SlotEffect.ShowRing -> steps += TelecomStep.AddIncoming(effect.call)
            is SlotEffect.ClearRing -> steps += if (event is SlotEvent.Answer && event.id == effect.id) {
                TelecomStep.Answer(effect.id)
            } else {
                TelecomStep.Disconnect(effect.id, ringEnd(effect.id, event, effects))
            }
            is SlotEffect.Hold -> steps += TelecomStep.Hold(effect.id)
            is SlotEffect.Resume -> steps += TelecomStep.Resume(effect.id)
            is SlotEffect.End -> if (outgoing != null) steps += TelecomStep.Disconnect(effect.id, TelecomEnd.LOCAL)
            is SlotEffect.SendDecline, is SlotEffect.Missed -> Unit
        }
    }
    when (event) {
        is SlotEvent.Register -> if (outgoing != null) steps += TelecomStep.AddOutgoing(outgoing)
        is SlotEvent.Ended -> steps += TelecomStep.Disconnect(event.id, endOf(event.id).telecomEnd)
        else -> Unit
    }
    return steps
}

/** A showing ring cleared without its answer: declined here, missed, its own end, or else over on this side (a sign-out, an adopting call). */
private fun ringEnd(id: String, event: SlotEvent, effects: List<SlotEffect>): TelecomEnd = when {
    effects.any { it is SlotEffect.SendDecline && it.call.id == id } -> TelecomEnd.REJECTED
    effects.any { it is SlotEffect.Missed && it.call.id == id } -> TelecomEnd.MISSED
    event is SlotEvent.RingEnded && event.id == id -> event.why.telecomEnd
    else -> TelecomEnd.LOCAL
}
