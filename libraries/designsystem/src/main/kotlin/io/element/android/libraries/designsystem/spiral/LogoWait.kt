/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long the logo has been drawn, by whomever. A wait is over when nobody draws it any more. Only on the main thread. */
internal class LogoWait(
    private val timeSource: TimeSource,
) {
    private var owners = 0
    private var start: TimeMark? = null

    fun elapsed(): Duration = start?.elapsedNow() ?: Duration.ZERO

    fun enter() {
        if (owners++ == 0) start = timeSource.markNow()
    }

    fun leave() {
        if (--owners == 0) start = null
    }
}
