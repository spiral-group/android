/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.audio

import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import kotlinx.coroutines.flow.StateFlow

/**
 * The process's call audio (K1–K3 § 6.6, W7 § 5.5, iOS `NativeCallAudio`): focus, the communication mode, the route and the
 * tones. Shared by every call: each claims it under its id, and the last release gives it all back. Which route a call has
 * is the core's [io.element.android.features.spiralcall.core.SpeakerRegister]; Android only does what it says.
 */
interface CallAudio {
    /** A phone call (`MODE_IN_CALL`) has the audio: every Spiral call is held for it, and resumes when it is over. */
    val isPhoneCallActive: StateFlow<Boolean>

    /** Android records silence for us: another app has the microphone, or its quick-settings switch is off (W7 § 10.2). */
    val isMicrophoneSilenced: StateFlow<Boolean>

    /** Where the call in use can sound, and where it does. */
    val routes: StateFlow<AudioRoutes>

    /** [owner]'s call starts: focus, `MODE_IN_COMMUNICATION` and its route, the speaker by default for video or one's assistant. */
    fun claim(owner: String, media: CallMedia, scope: CallScope)

    /** [owner]'s call is over. The last one gives back the mode it found, the communication device and the focus. */
    fun release(owner: String)

    /** [owner]'s camera turned on: the speaker, as a default an external device takes. */
    fun cameraTurnedOn(owner: String)

    /** [owner]'s interpreter starts: off the earpiece, onto the speaker, unless an external device has the sound. A later pick is kept. */
    fun interpreterStarted(owner: String)

    /** The person's pick for the call in use. */
    fun selectRoute(route: AudioRoute)

    fun playTone(tone: CallTone)

    fun stopTone()
}

data class AudioRoutes(val available: List<AudioRoute> = emptyList(), val selected: AudioRoute? = null) {
    /** With a device besides the phone's own, the speaker button opens a picker (W7 § 5.5); else it toggles. */
    val hasExternal: Boolean get() = available.any { it is AudioRoute.External }
}

sealed interface AudioRoute {
    data object Earpiece : AudioRoute
    data object Speaker : AudioRoute

    /** A headset, a car or a USB device; [name] as the system gives it, for the picker. */
    data class External(val id: Int, val name: String, val kind: Kind) : AudioRoute {
        enum class Kind { BLUETOOTH, WIRED, USB, OTHER }
    }
}
