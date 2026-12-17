/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.core.spiral

import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Records that a picker the app itself launched (the camera for a photo or a video, the photo
 * picker, the file picker) is open, so the lock screen doesn't treat the trip there as a leave.
 *
 * The operator's decision on N9 (security baseline, 2026-12-07, «Не блокувати для своїх
 * пікерів»): the lock's grace period stays zero, so home, the app switcher or the share sheet's
 * target app lock at once; only a trip to our own picker is let through.
 *
 * Only the trip to the background that the launch itself causes counts: one that comes within
 * [LAUNCH_WINDOW] of [begin]. A later one is a leave, whatever is still open: Home from the photo
 * picker's half sheet (Android 13+ shows it without stopping the app, so the launch causes no
 * trip at all), or the next Home after a trip whose answer was dropped because its screen had
 * gone. The launch [begin]s it; the picker's answer, a launch that found no app, or the app's
 * return to the foreground [end]s it.
 *
 * Leaving from inside the picker (Home in the camera app) can't be told from staying there: the
 * app is in the background either way. Only [LIMIT] bounds it: the lock comes down after a minute.
 */
object SpiralPickerTrip {
    /** How long the app may stay behind its own picker before the lock comes down anyway (the operator, 2026-12-07: «1 хвилина»). */
    val LIMIT: Duration = 1.minutes

    /**
     * How soon after the launch its own trip to the background comes: the picker's activity starts in front of ours (under a
     * second, a cold camera included), then the process lifecycle reports the app stopped 700 ms after its last activity
     * stopped (ProcessLifecycleOwner's delay). Three seconds hold that with room for a slow phone, and leave a person little
     * time to press Home from a sheet and still get the minute.
     */
    val LAUNCH_WINDOW: Duration = 3.seconds

    private const val NONE = Long.MIN_VALUE

    /** Milliseconds on a clock that only goes forward; tests set their own. */
    var clock: () -> Long = { System.nanoTime() / 1_000_000 }

    private val begunAt = AtomicLong(NONE)

    /** Whether a picker the app launched is open now. */
    val isOpen: Boolean get() = begunAt.get() != NONE

    /** Called right before the app launches a picker. */
    fun begin() = begunAt.set(clock())

    /** Called when the picker answers, a launch fails, or the app is back in the foreground. */
    fun end() = begunAt.set(NONE)

    /**
     * The grace period the lock screen waits for, the app having just gone to the background: [elementGrace] (zero in Spiral),
     * or [LIMIT] when this trip to the background is the one a picker's launch caused.
     */
    fun gracePeriod(elementGrace: Duration): Duration {
        val begun = begunAt.get()
        val isTheLaunch = begun != NONE && (clock() - begun).milliseconds <= LAUNCH_WINDOW
        return if (isTheLaunch) maxOf(elementGrace, LIMIT) else elementGrace
    }
}
