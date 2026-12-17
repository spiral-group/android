/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.system

import android.view.Window
import android.view.WindowManager
import java.util.WeakHashMap

/**
 * `FLAG_SECURE` on a window while anything holds it (security baseline F8): a screen with a secret on it, or the app lock below
 * Android 13. The flag is cleared when the last holder lets go, so one screen leaving never takes it from another, and every other screen
 * stays capturable. Main thread only, as the window's flags are.
 */
object SecureWindow {
    private val holders = WeakHashMap<Window, MutableSet<Any>>()

    fun hold(window: Window, holder: Any) {
        holders.getOrPut(window) { mutableSetOf() } += holder
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun release(window: Window, holder: Any) {
        val held = holders[window] ?: return
        held -= holder
        if (held.isEmpty()) {
            holders.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
