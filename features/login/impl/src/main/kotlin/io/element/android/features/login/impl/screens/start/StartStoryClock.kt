/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.EnumSet
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The time of one slide. Whoever drives it calls [tick] every [TICK]; it stands still for as long as there is a reason to.
 */
@Stable
internal class StartStoryClock {
    enum class PauseReason {
        /** A finger is on the story. */
        Touch,

        /** Animations are removed on this device. */
        ReduceMotion,

        /** TalkBack, or a service like Switch Access. */
        ScreenReader,

        /** The story has the focus of a keyboard. */
        KeyboardFocus,

        /** A preview or a test of one. */
        Inspection,

        /** Something is over the screen. */
        NotResumed,
    }

    private val pauseReasons = EnumSet.noneOf(PauseReason::class.java)
    private var ticks by mutableIntStateOf(0)

    /** From 0 to 1. To be read while drawing, so that a tick draws the bars and composes nothing. */
    val progress: Float get() = ticks.toFloat() / TICKS_PER_SLIDE

    fun setPaused(reason: PauseReason, isPaused: Boolean) {
        if (isPaused) pauseReasons.add(reason) else pauseReasons.remove(reason)
    }

    fun restart() {
        ticks = 0
    }

    /** @return whether the slide's time is over. */
    fun tick(): Boolean {
        if (pauseReasons.isNotEmpty()) return false
        ticks = (ticks + 1).coerceAtMost(TICKS_PER_SLIDE)
        return ticks == TICKS_PER_SLIDE
    }

    companion object {
        val SLIDE: Duration = 4.seconds
        val TICK: Duration = 50.milliseconds
        private val TICKS_PER_SLIDE = (SLIDE / TICK).toInt()
    }
}
