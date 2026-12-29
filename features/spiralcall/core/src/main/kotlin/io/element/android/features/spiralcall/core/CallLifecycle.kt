/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * Why a call could not be placed or carried on (W7 § 2). iOS's `audioReset` has no Android cause. [COULD_NOT_CONNECT_TO_CALL] is iOS's
 * `couldNotConnectToCall` (1.0.4, the ring bound): the join didn't reach the room in time, its members unread, its ring not started, or
 * the SDK silent past the ceiling; not the media server's [COULD_NOT_CONNECT]. It is the words of the person starting the call;
 * [COULD_NOT_CONNECT_TO_JOIN] (iOS's `couldNotConnectToJoin`) the same for one answering a ring or joining a call already running.
 * [RING_REFUSED]: a verified person's identity or device is in question, so nobody was rung; the person calling decides.
 * [RING_KEYS_NOT_SHARED]: the ring's keys didn't go out, so nobody was rung.
 */
enum class CallFailure {
    COULD_NOT_JOIN,
    COULD_NOT_CONNECT_TO_CALL,
    COULD_NOT_CONNECT_TO_JOIN,
    RING_REFUSED,
    RING_KEYS_NOT_SHARED,
    SERVER_UNREACHABLE,
    COULD_NOT_CONNECT,
    DISCONNECTED,
}

/** Why a call ended (W7 § 2): the text, the tone and how long the screen stays come from it. */
sealed interface CallEnd {
    data object UserHungUp : CallEnd
    data object RemoteEnded : CallEnd
    data object Declined : CallEnd
    data object Unanswered : CallEnd
    data object EveryoneLeft : CallEnd
    data object ConnectionLost : CallEnd
    data class Failed(val failure: CallFailure) : CallEnd
}

/** The call apart from any hold. */
enum class CallPhase { CONNECTING, RINGING, CONNECTED, RECONNECTING }

/**
 * Why the call is held. Every cause has to go before it resumes: iOS resumes a call held both ways when CallKit lifts its
 * hold (K1–K3 § 0.13, vector L31), a difference on purpose.
 */
enum class HoldCause { PHONE_CALL, OTHER_CALL }

enum class CallTimer { RING, RECONNECT, PEER_WAIT }

/** What the state machine reads of whom the call is with; who they are and what counts is Rust's (`spiral_call_party`). */
data class CallParty(
    /** Somebody it is with is here, or may still be arriving. */
    val mayBeHere: Boolean = false,
    /** Somebody it is with answered it, once and for good. */
    val isAnswered: Boolean = false,
    /** It was answered, and nobody it is with is here any more. Never while it rings. */
    val isOver: Boolean = false,
)

data class Lifecycle(
    val scope: CallScope,
    val isAnswer: Boolean = false,
    val phase: CallPhase = CallPhase.CONNECTING,
    val holds: Set<HoldCause> = emptySet(),
    val stopping: CallEnd? = null,
    val ended: CallEnd? = null,
    /** This join notified the room. */
    val rang: Boolean = false,
    /** The connect landed, and nothing has put it back. */
    val isTransportUp: Boolean = false,
    /** Microphone published, and the camera of a video call tried. */
    val isMediaReady: Boolean = false,
    val didRejoin: Boolean = false,
    /** The last [CallParty.mayBeHere]: the wait for a peer stands still meanwhile. */
    val isAnyoneInCall: Boolean = false,
    val waitsForPeer: Boolean = false,
    val timers: Set<CallTimer> = emptySet(),
) {
    val isOver get() = ended != null || stopping != null
    val isHeld get() = holds.isNotEmpty()

    /** A second Spiral call has the microphone and the speaker: nothing of this one may play. */
    val holdSilencesMedia get() = HoldCause.OTHER_CALL in holds
}

sealed interface CallEvent {
    /** The join landed and sent a notification; before the media is up. */
    data object Rang : CallEvent
    data object TransportUp : CallEvent
    data object MediaReady : CallEvent
    data class StartFailed(val failure: CallFailure) : CallEvent
    data class PartyChanged(val party: CallParty) : CallEvent
    data object PeerDeclined : CallEvent
    data class TimerFired(val timer: CallTimer) : CallEvent

    /** A full reconnect began, or a resume (`Room.isResuming`). */
    data object Reconnecting : CallEvent
    data object Reconnected : CallEvent

    /** A `Disconnected` that is neither ours nor a failed connect's. */
    data object TransportLost : CallEvent
    data object RejoinConnected : CallEvent
    data object RejoinFailed : CallEvent

    /**
     * A hold while the call rings out is dropped for good, as on iOS (`canBeHeld`): when a phone call is still in progress
     * as the ring is answered, the session (K3) feeds [Hold] again.
     */
    data class Hold(val cause: HoldCause) : CallEvent
    data class Unhold(val cause: HoldCause) : CallEvent
    data class HangUp(val end: CallEnd = CallEnd.UserHungUp) : CallEvent

    /** The core said the session is over. */
    data object CoreEnded : CallEvent
    data object TornDown : CallEvent
}

/** What the session does, in this order. Starting a timer that runs restarts it. */
sealed interface CallEffect {
    data class Start(val timer: CallTimer) : CallEffect
    data class Cancel(val timer: CallTimer) : CallEffect

    /** Mute and tell the peers, or restore and tell them. One after another, never overlapping. */
    data class TellHold(val held: Boolean) : CallEffect
    data object Rejoin : CallEffect

    /** [quiet]: a failed start, which disconnects before it leaves and plays no tone. */
    data class TearDown(val end: CallEnd, val quiet: Boolean = false) : CallEffect
}

/**
 * One call's state machine (K1–K3 § 5.1), the same rules as iOS's `NativeCallSession`. Pure: the same state and event
 * always give the same state and effects; time comes in as [CallEvent.TimerFired], and every effect is a value.
 *
 * The runner's contract: [CallEffect.TearDown] runs W7 § 3 "Stop" in order (or, `quiet`, disconnect → leave → release,
 * no tone), then feeds [CallEvent.TornDown]. [CallEffect.Start]/[CallEffect.Cancel] are one job per timer with the
 * durations of the bounds; a timer that fires after its cancel can't, both happen in the loop. [CallEffect.TellHold]
 * effects run one after another. [CallEvent.Reconnecting] and [CallEvent.TransportLost] are fed only for our connection.
 */
fun Lifecycle.reduce(event: CallEvent): Pair<Lifecycle, List<CallEffect>> {
    if (ended != null) return this to emptyList()
    if (stopping != null) {
        return if (event is CallEvent.TornDown) copy(stopping = null, ended = stopping) to emptyList() else this to emptyList()
    }
    return when (event) {
        CallEvent.Rang -> copy(rang = true).let {
            if (scope == CallScope.GROUP) it to emptyList() else it.copy(phase = CallPhase.RINGING).start(CallTimer.RING)
        }
        CallEvent.TransportUp -> copy(isTransportUp = true) to emptyList()
        CallEvent.MediaReady -> {
            val promoted = if (!rang || scope == CallScope.GROUP) CallPhase.CONNECTED else phase
            // A join that isn't a fresh ring waits for somebody; a group joined, not answered, waits for good.
            val waits = !rang && (isAnswer || scope != CallScope.GROUP)
            copy(isMediaReady = true, phase = promoted, waitsForPeer = waits).updatePeerWait()
                .before(if (isHeld) listOf(CallEffect.TellHold(true)) else emptyList())
        }
        is CallEvent.StartFailed -> stop(CallEnd.Failed(event.failure), quiet = true)
        is CallEvent.PartyChanged -> onParty(event.party)
        CallEvent.PeerDeclined ->
            if (scope == CallScope.DIRECT && phase == CallPhase.RINGING) stop(CallEnd.Declined) else this to emptyList()
        is CallEvent.TimerFired -> copy(timers = timers - event.timer).onTimer(event.timer)
        CallEvent.Reconnecting -> when (phase) {
            CallPhase.CONNECTED -> copy(phase = CallPhase.RECONNECTING).start(CallTimer.RECONNECT).then { updatePeerWait() }
            CallPhase.CONNECTING, CallPhase.RINGING, CallPhase.RECONNECTING -> this to emptyList()
        }
        CallEvent.Reconnected, CallEvent.RejoinConnected -> when (phase) {
            CallPhase.RECONNECTING -> copy(phase = CallPhase.CONNECTED).cancel(CallTimer.RECONNECT).then { updatePeerWait() }
            CallPhase.CONNECTING, CallPhase.RINGING, CallPhase.CONNECTED -> this to emptyList()
        }
        CallEvent.TransportLost -> {
            val mayRejoin = !didRejoin && isTransportUp && (isHeld || phase == CallPhase.CONNECTED || phase == CallPhase.RECONNECTING)
            if (!mayRejoin) {
                stop(CallEnd.Failed(CallFailure.DISCONNECTED))
            } else {
                copy(didRejoin = true, phase = CallPhase.RECONNECTING).start(CallTimer.RECONNECT).then { updatePeerWait() }.after(CallEffect.Rejoin)
            }
        }
        CallEvent.RejoinFailed -> stop(CallEnd.ConnectionLost)
        is CallEvent.Hold -> when {
            event.cause in holds -> this to emptyList()
            isHeld -> copy(holds = holds + event.cause) to emptyList()
            phase == CallPhase.RINGING -> this to emptyList()
            else -> copy(holds = setOf(event.cause)).let { it to if (it.isMediaReady) listOf(CallEffect.TellHold(true)) else emptyList() }
        }
        is CallEvent.Unhold -> {
            val left = holds - event.cause
            copy(holds = left) to if (isHeld && left.isEmpty() && isMediaReady) listOf(CallEffect.TellHold(false)) else emptyList()
        }
        is CallEvent.HangUp -> stop(event.end)
        CallEvent.CoreEnded -> stop(CallEnd.RemoteEnded)
        CallEvent.TornDown -> this to emptyList()
    }
}

private fun Lifecycle.onParty(party: CallParty): Pair<Lifecycle, List<CallEffect>> {
    val next = copy(isAnyoneInCall = party.mayBeHere)
    return when {
        party.isOver -> next.stop(if (scope == CallScope.GROUP) CallEnd.EveryoneLeft else CallEnd.RemoteEnded)
        party.isAnswered && phase == CallPhase.RINGING -> next.copy(phase = CallPhase.CONNECTED).cancel(CallTimer.RING).then { updatePeerWait() }
        else -> next.updatePeerWait()
    }
}

private fun Lifecycle.onTimer(timer: CallTimer): Pair<Lifecycle, List<CallEffect>> = when (timer) {
    CallTimer.RING -> if (phase == CallPhase.RINGING) stop(CallEnd.Unanswered) else this to emptyList()
    CallTimer.RECONNECT -> if (phase == CallPhase.RECONNECTING) stop(CallEnd.ConnectionLost) else this to emptyList()
    CallTimer.PEER_WAIT -> when {
        isAnyoneInCall || phase != CallPhase.CONNECTED -> this to emptyList()
        else -> stop(if (scope == CallScope.GROUP) CallEnd.EveryoneLeft else CallEnd.RemoteEnded)
    }
}

private fun Lifecycle.updatePeerWait(): Pair<Lifecycle, List<CallEffect>> = when {
    !waitsForPeer -> this to emptyList()
    isAnyoneInCall || phase == CallPhase.RECONNECTING -> if (CallTimer.PEER_WAIT in timers) cancel(CallTimer.PEER_WAIT) else this to emptyList()
    CallTimer.PEER_WAIT in timers -> this to emptyList()
    else -> start(CallTimer.PEER_WAIT)
}

private fun Lifecycle.stop(end: CallEnd, quiet: Boolean = false): Pair<Lifecycle, List<CallEffect>> =
    copy(stopping = end, timers = emptySet()) to
        timers.sorted().map { CallEffect.Cancel(it) } + CallEffect.TearDown(end, quiet)

private fun Lifecycle.start(timer: CallTimer) = copy(timers = timers + timer) to listOf<CallEffect>(CallEffect.Start(timer))
private fun Lifecycle.cancel(timer: CallTimer) = copy(timers = timers - timer) to listOf<CallEffect>(CallEffect.Cancel(timer))
private inline fun Pair<Lifecycle, List<CallEffect>>.then(block: Lifecycle.() -> Pair<Lifecycle, List<CallEffect>>) =
    first.block().let { it.first to second + it.second }
private fun Pair<Lifecycle, List<CallEffect>>.before(effects: List<CallEffect>) = first to effects + second
private fun Pair<Lifecycle, List<CallEffect>>.after(effect: CallEffect) = first to second + effect
