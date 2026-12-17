/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Whether a protected button just dropped a touch that came through another app's window (security baseline F13), shared by the buttons
 * of one screen and the one [ObscuredTouchMessage] that says why. Set by [dropObscuredTouches]; it can only be set below Android 12.
 */
@Stable
class ObscuredTouchNotice internal constructor(
    isShown: Boolean,
    /** Whether the reason's place is held while hidden: below Android 12, where touches are dropped. */
    internal val holdsPlace: Boolean,
) {
    /** Whether the reason is shown. */
    var isShown by mutableStateOf(isShown)
        private set

    /** Counts the dropped gestures, so that each one shows the reason for its own few seconds. */
    internal var drops by mutableIntStateOf(0)
        private set

    internal fun show() {
        isShown = true
        drops++
    }

    internal fun clear() {
        isShown = false
    }
}

/**
 * One per screen (or dialog) for its protected buttons. For previews only: [isShown] draws the reason, and [previewBelowAndroid12] draws
 * the place it holds there while hidden.
 */
@Composable
fun rememberObscuredTouchNotice(isShown: Boolean = false, previewBelowAndroid12: Boolean = false): ObscuredTouchNotice = remember {
    ObscuredTouchNotice(isShown = isShown, holdsPlace = previewBelowAndroid12 || Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
}
