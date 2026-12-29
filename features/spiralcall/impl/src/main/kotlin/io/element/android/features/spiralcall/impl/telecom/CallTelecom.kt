/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery

/**
 * The process's calls as Android's Telecom knows them (Android 1.0.1 T1, `core-telecom-and-contacts.md` § 2): a headset's button,
 * a car, a watch, a phone call that holds ours. It follows the registry's slots and drives the registry through [TelecomActions];
 * it never decides a call's state itself. Every call is known to Telecom by its registry id.
 */
interface CallTelecom {
    /** The registry, for what Telecom asks of a call. Bound once, before the first [update]. */
    fun bind(actions: TelecomActions)

    /** One step of the slots: [steps] in order (`telecomSteps`), and the slots after it. On the calls' thread. */
    fun update(steps: List<TelecomStep>, slots: Slots)

    /** Call [id]'s session connected: an outgoing call Telecom is dialing is active now. */
    fun connected(id: String)

    /** The room has the ring of our call [id]: what is kept of it for the system's call log goes when it is deleted from the history. */
    fun rang(id: String, ring: SpiralCallQuery)

    /** Whether Telecom has call [id], or is taking it: its audio focus, mode and route are Telecom's then. Any thread. */
    fun holds(id: String): Boolean

    /** The call audio, told about Telecom's routes and holds. Set once. */
    fun setAudioListener(listener: TelecomAudioListener)

    /** The person picked endpoint [key] for call [id]. */
    fun requestEndpoint(id: String, key: String)

    /** The phone call that held our calls is over, as the audio mode says: the active call is Telecom's active one again. */
    fun phoneCallOver()
}

/** What Telecom asks of the registry: from a headset, a car, a watch, or Telecom's own rules. */
interface TelecomActions {
    /** What Telecom is told of call [id]: its title (the person for a DM, «Room — Person» for a group) and its kind; null once it's gone. */
    suspend fun describe(id: String, isIncoming: Boolean): TelecomCallAttributes?

    /** Answer ring [id]. True once the registry took the answer (not when the room connected); false: it couldn't. */
    suspend fun answer(id: String): Boolean

    /** Telecom ended call or ring [id]: a ring is declined ([isRejected]) or missed, a call hangs up. */
    fun ended(id: String, isRejected: Boolean)

    /** Telecom asks that held call [id] be the active one (a car's or a watch's swap). */
    fun resume(id: String)
}

/** Where Telecom can put a call's sound, as Telecom names it. [key] is its endpoint's identifier. */
data class TelecomEndpoint(val key: String, val kind: Kind, val name: String) {
    enum class Kind { EARPIECE, SPEAKER, BLUETOOTH, WIRED, STREAMING, UNKNOWN }
}

/** The call audio's side of Telecom: its routes, and the holds a phone call or another app put on ours. */
interface TelecomAudioListener {
    /** Call [id]'s endpoints, and where its sound is now. */
    fun onEndpoints(id: String, available: List<TelecomEndpoint>, current: TelecomEndpoint?)

    /** Telecom held our calls for another one (a phone call, another app's), or that hold is over. */
    fun onSystemHold(isHeld: Boolean)

    /** Telecom couldn't take call [id]: its audio is ours again, as before Telecom. */
    fun onTelecomLost(id: String)
}

/** No Telecom (API < 26, no telecom feature, or a test): every call is the app's own, as before T1. */
object NoTelecom : CallTelecom {
    override fun bind(actions: TelecomActions) = Unit

    override fun update(steps: List<TelecomStep>, slots: Slots) = Unit

    override fun connected(id: String) = Unit

    override fun rang(id: String, ring: SpiralCallQuery) = Unit

    override fun holds(id: String) = false

    override fun setAudioListener(listener: TelecomAudioListener) = Unit

    override fun requestEndpoint(id: String, key: String) = Unit

    override fun phoneCallOver() = Unit
}
