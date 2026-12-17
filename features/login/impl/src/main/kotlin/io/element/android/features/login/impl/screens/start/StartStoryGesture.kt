/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What a touch of the story means. */
internal object StartStoryGesture {
    /** A touch that lasts longer is a hold. */
    val tapTimeout: Duration = 250.milliseconds

    /** When a hold is shown. */
    val holdDelay: Duration = 200.milliseconds

    /** A touch that moves as far, on either axis, is a drag. */
    val tapSlop: Dp = 20.dp

    /**
     * The step of a touch that ended: to the next slide on the trailing two thirds, to the previous one on the leading third. Nothing
     * for a hold and for a drag. [x] is where it ended, from the left edge of the story.
     */
    fun step(duration: Duration, movedX: Dp, movedY: Dp, x: Dp, width: Dp, isRtl: Boolean): Int? {
        val isTap = duration < tapTimeout && abs(movedX.value) < tapSlop.value && abs(movedY.value) < tapSlop.value
        if (!isTap) return null
        val isLeadingThird = if (isRtl) x > width * (2f / 3f) else x < width / 3
        return if (isLeadingThird) -1 else 1
    }
}

/** The stories wrap both ways. */
internal fun wrappedIndex(index: Int, count: Int): Int = index.mod(count)
