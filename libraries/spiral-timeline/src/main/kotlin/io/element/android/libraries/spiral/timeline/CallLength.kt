/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlin.time.Duration

/**
 * A call's length as its tile and its room list row say it: without the units that are zero, fractions cut, hours never rolled into days.
 * All zero is [hours] = [minutes] = null and [seconds] = 0.
 */
data class CallLength(val hours: Long?, val minutes: Int?, val seconds: Int?) {
    companion object {
        fun of(length: Duration): CallLength = length.toComponents { hours, minutes, seconds, _ ->
            CallLength(
                hours = hours.takeIf { it > 0 },
                minutes = minutes.takeIf { it > 0 },
                seconds = seconds.takeIf { it > 0 || hours == 0L && minutes == 0 },
            )
        }
    }
}
