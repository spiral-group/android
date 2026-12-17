/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * When a video page starts and stops by itself (W10 § 6.1, A16 plan § 3.5): only a page that really settled plays, each time
 * it settles, and leaving it pauses it. A file that finishes downloading, or the player getting ready again, never restarts
 * a video the person paused.
 */
class VideoAutoplay(private val autoplay: Boolean) {
    enum class Action { Play, Pause, None }

    /** Whether the next time the page is displayed and ready, it plays. */
    var needsPlay: Boolean by mutableStateOf(autoplay)
        private set

    /** The pager settled on this page ([isDisplayed]) or left it. */
    fun onDisplayedChange(isDisplayed: Boolean) {
        if (isDisplayed && autoplay) needsPlay = true
    }

    /** What the player does now. */
    fun decide(isDisplayed: Boolean, isReady: Boolean, isPlaying: Boolean): Action = when {
        needsPlay && isDisplayed && isReady && !isPlaying -> {
            needsPlay = false
            Action.Play
        }
        !isDisplayed && isPlaying -> Action.Pause
        else -> Action.None
    }

    companion object {
        /** The big ▶ stands over a video before its first frame plays and after its end (W10 § 6.1). */
        fun showsBigPlay(isPlaying: Boolean, progressMillis: Long, durationMillis: Long): Boolean =
            !isPlaying && (progressMillis == 0L || durationMillis in 1..progressMillis)
    }
}
