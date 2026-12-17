/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import io.element.android.libraries.androidutils.system.SecureWindow

/**
 * Keeps the screen out of screenshots, screen recordings, casting and the recents thumbnail while it is shown (security baseline F8):
 * for a secret such as the recovery key or the PIN. The other screens stay capturable.
 */
@Composable
fun SecureScreen() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val holder = Any()
        SecureWindow.hold(window, holder)
        onDispose { SecureWindow.release(window, holder) }
    }
}
