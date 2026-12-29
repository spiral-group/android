/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/** How a call starts. Afterwards "video" means somebody's camera or screen is live, not a kind of call. */
enum class CallMedia { AUDIO, VIDEO }

/**
 * A video call starts on the loudspeaker, and so does a call with one's own assistant: it is talked to with the phone
 * away from the ear. Headphones, Bluetooth or a car keep the sound (W7 § 5.5, iOS `NativeCallSpeakerPolicy`).
 */
fun startsOnSpeaker(media: CallMedia, scope: CallScope, hasExternalRoute: Boolean): Boolean =
    !hasExternalRoute && (media == CallMedia.VIDEO || scope == CallScope.ASSISTANT)

/** A speaker from a default, not from the person, gives way to an external route found when the audio activates. */
fun keepsSpeakerAtActivation(isSpeakerEnabled: Boolean, isDefaulted: Boolean, hasExternalRoute: Boolean): Boolean =
    isSpeakerEnabled && !(isDefaulted && hasExternalRoute)

/**
 * The interpreter's start brings the call off the earpiece, so that the person beside hears the translation; headphones, Bluetooth or a car
 * keep the sound (question 407, iOS `NativeCallSpeakerPolicy.interpreterMovesToSpeaker`).
 */
fun interpreterMovesToSpeaker(isSpeakerEnabled: Boolean, hasExternalRoute: Boolean): Boolean = !isSpeakerEnabled && !hasExternalRoute

/** An audio device came or went (headphones, Bluetooth, a car). */
enum class DeviceChange { ARRIVED, GONE }

/** What a device coming or going does to the call's route. */
sealed interface RouteChange {
    /** The call follows the output the system chose. */
    data class Follows(val speaker: Boolean) : RouteChange

    /** The device went, and the call goes back to the loudspeaker over the earpiece the system chose. */
    data object ReturnsToSpeaker : RouteChange
}

/**
 * The call follows the system's output, except that when a device goes, a call that returns to the speaker
 * ([SpeakerRegister.returnsToSpeaker]) gets it back unless another external device carries the sound.
 */
fun routeAfterDeviceChange(change: DeviceChange, speakerIsOutput: Boolean, hasExternalOutput: Boolean, returnsToSpeaker: Boolean): RouteChange =
    when (change) {
        DeviceChange.ARRIVED -> RouteChange.Follows(speakerIsOutput)
        DeviceChange.GONE -> if (returnsToSpeaker && !hasExternalOutput) RouteChange.ReturnsToSpeaker else RouteChange.Follows(speakerIsOutput)
    }

/**
 * Each call's own speaker (iOS `NativeCallSpeakerRegister`, question 407). A held call keeps its route, the call that
 * resumes gets its own back, and only the call in use is changed by a pick, a default or a device. Keyed by the call's
 * id; immutable, every change returns the next register.
 */
data class SpeakerRegister(
    private val states: Map<String, State> = emptyMap(),
    /** Calls with one's own assistant: the loudspeaker is where they go back to when a device goes. */
    private val assistantCalls: Set<String> = emptySet(),
    /** Calls in which the person picked the earpiece; sticky until they pick the speaker. */
    private val earpiecePicks: Set<String> = emptySet(),
    /** The call whose route is in use. */
    val current: String? = null,
) {
    /** [isDefaulted]: from a default (the start's, a camera's), not from the person: an external route takes it. */
    data class State(val isEnabled: Boolean, val isDefaulted: Boolean) {
        companion object {
            /** Off the speaker, nothing defaulted: a call's route before anything chose one. */
            val OFF = State(isEnabled = false, isDefaulted = false)
        }
    }

    val isSpeakerEnabled: Boolean get() = state(current).isEnabled

    fun state(call: String?): State = call?.let { states[it] } ?: State.OFF

    /** A call starts, and its route is the one in use. */
    fun start(call: String, onSpeaker: Boolean, isAssistantCall: Boolean = false) = copy(
        current = call,
        states = states + (call to State(isEnabled = onSpeaker, isDefaulted = onSpeaker)),
        assistantCalls = if (isAssistantCall) assistantCalls + call else assistantCalls,
    )

    /** A voice call with one's own assistant, unless the person picked the earpiece in it. A video call follows the system. */
    fun returnsToSpeaker(isVideo: Boolean): Boolean {
        val call = current ?: return false
        return !isVideo && call in assistantCalls && call !in earpiecePicks
    }

    /** A held call comes back with its own route. */
    fun resume(call: String) = copy(current = call)

    /** The person's pick of the speaker or the earpiece on the call in use, or the interpreter's move to the speaker. */
    fun choose(isEnabled: Boolean): SpeakerRegister {
        val call = current ?: return this
        return copy(
            states = states + (call to State(isEnabled = isEnabled, isDefaulted = false)),
            earpiecePicks = if (isEnabled) earpiecePicks - call else earpiecePicks + call,
        )
    }

    /** The person's pick of an external device on the call in use. Not an earpiece pick. */
    fun chooseExternal(): SpeakerRegister {
        val call = current ?: return this
        return copy(states = states + (call to State.OFF))
    }

    /** A camera turned on puts the call in use on the speaker, as a default. */
    fun applyVideoDefault(): SpeakerRegister {
        val call = current ?: return this
        return copy(states = states + (call to State(isEnabled = true, isDefaulted = true)))
    }

    /** The audio (re)activated: a default speaker gives way to an external route found there. Second: whether it did. */
    fun settle(hasExternalRoute: Boolean): Pair<SpeakerRegister, Boolean> {
        val call = current ?: return this to false
        val state = states[call] ?: return this to false
        if (!state.isEnabled || keepsSpeakerAtActivation(state.isEnabled, state.isDefaulted, hasExternalRoute)) return this to false
        return copy(states = states + (call to State.OFF)) to true
    }

    /** A device came or went and the system chose the output. Second: whether the call's route changed. */
    fun follow(change: RouteChange): Pair<SpeakerRegister, Boolean> {
        val call = current ?: return this to false
        val new = when (change) {
            is RouteChange.Follows -> State(isEnabled = change.speaker, isDefaulted = false)
            RouteChange.ReturnsToSpeaker -> State(isEnabled = true, isDefaulted = true)
        }
        // A speaker the call already has stays as it is, the person's included: only a change of output is the device's.
        if (state(call).isEnabled == new.isEnabled) return this to false
        return copy(states = states + (call to new)) to true
    }

    /** What a call had before its hold, back after it, only over a default that changed it meanwhile. Second: restored. */
    fun restore(saved: State, call: String): Pair<SpeakerRegister, Boolean> {
        val state = states[call] ?: return this to false
        if (state == saved || !state.isDefaulted) return this to false
        return copy(states = states + (call to saved)) to true
    }

    fun release(call: String) = copy(
        states = states - call,
        assistantCalls = assistantCalls - call,
        earpiecePicks = earpiecePicks - call,
        current = if (current == call) null else current,
    )
}
