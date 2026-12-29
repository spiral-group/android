/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * Under Telecom the devices are Telecom's (2026-12-27, a call whose sound went to a watch by itself). It lists a watch like buds, and what
 * a device is can't be read without `BLUETOOTH_CONNECT`; Telecom knows, and leaves a watch out unless it is in use. So the app asks for the
 * speaker, the earpiece and the person's own pick, and any other device has the sound only when Telecom puts it there.
 */
enum class SoundPlace { EARPIECE, SPEAKER, DEVICE }

/** One of the places Telecom offers a call, [key] its name for it. */
data class SoundEndpoint(val key: String, val place: SoundPlace)

/**
 * The call's own place off the default. [key]: the device's, for [SoundPlace.DEVICE]. [isPersons]: the person said so, and no device came
 * since; else it is where Telecom had the sound, or a pick that a device which came may take.
 */
data class SoundPick(val place: SoundPlace, val key: String? = null, val isPersons: Boolean)

/**
 * How long Telecom has, after a call starts, a device comes or goes, or another call ends, before the app's own default is asked over a
 * device that is listed without the sound. Real buds are listed at once and have the sound once Bluetooth connected them: 0.6 s in the
 * phone's log, and a request of ours meanwhile would count as the person's and keep the sound from them. Two seconds is what Core-Telecom
 * 1.1.0 itself waits for Bluetooth at a call's start (`CallSession.DELAY_INITIAL_ENDPOINT_SWITCH`).
 */
const val TELECOM_SETTLE_MS = 2_000L

/**
 * What to ask of Telecom, or null to leave the sound where Telecom has it. The person's pick is asked at once; the app's own wish waits
 * while Telecom [isSettling] and a device is there. With nothing wished for, only a speaker nobody chose is left for the earpiece.
 */
fun askOfTelecom(
    available: List<SoundEndpoint>,
    current: SoundEndpoint?,
    isSpeakerEnabled: Boolean,
    pick: SoundPick?,
    isSettling: Boolean,
): SoundEndpoint? {
    fun phones(place: SoundPlace) = available.firstOrNull { it.place == place }
    val wish = when {
        isSpeakerEnabled -> phones(SoundPlace.SPEAKER)
        pick?.place == SoundPlace.EARPIECE -> phones(SoundPlace.EARPIECE)
        else -> available.firstOrNull { it.key == pick?.key }
    } ?: phones(SoundPlace.EARPIECE).takeIf { current?.place == SoundPlace.SPEAKER }
    if (wish == null || wish.key == current?.key) return null
    val mayDeviceTakeIt = isSettling && (current?.place == SoundPlace.DEVICE || available.any { it.place == SoundPlace.DEVICE })
    return wish.takeIf { pick?.isPersons == true || !mayDeviceTakeIt }
}

/**
 * Whether the sound that moved [from] one place [to] another, with no device coming or going and not where the app [asked], is the call's
 * pick, made outside the app (the system's switcher, a car). While Telecom [isSettling] it moves the sound itself: off a watch that was
 * still active, onto buds; only the speaker is taken as it is, unless the person just picked in the app. During a phone call the sound is
 * the phone call's.
 */
fun isPickedOutside(
    from: SoundEndpoint?,
    to: SoundEndpoint?,
    asked: String?,
    pick: SoundPick?,
    isSettling: Boolean,
    isHeld: Boolean,
): Boolean = when {
    from == null || to == null || to.key == from.key || to.key == asked || isHeld -> false
    isSettling -> to.place == SoundPlace.SPEAKER && pick?.isPersons != true
    else -> true
}

/** Telecom had its time and has the sound on a device that is still there: the call goes with it, unless the person picked meanwhile. */
fun followsDevice(available: List<SoundEndpoint>, current: SoundEndpoint?, pick: SoundPick?): Boolean =
    current?.place == SoundPlace.DEVICE && current in available && pick?.isPersons != true
