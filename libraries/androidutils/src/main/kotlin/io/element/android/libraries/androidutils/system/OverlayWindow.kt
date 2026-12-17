/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.system

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.Window
import timber.log.Timber
import java.util.WeakHashMap

/** Holds and releases a window's hiding of other apps' overlays; [OverlayWindow] is the real one. */
interface OverlayHolds {
    fun hold(window: Window, holder: Any)

    fun release(window: Window, holder: Any)
}

/**
 * Other apps' overlays hidden over a window while anything holds it (security baseline F13): a screen where one tap decides, so an app
 * drawing over it can't leave a hole over the button. Hidden from Android 12 (`setHideOverlayWindows`); below that nothing happens here and
 * the confirming buttons drop obscured touches instead. System windows and accessibility overlays are never hidden. Shown again when the
 * last holder lets go, so one screen leaving never takes it from another. Main thread only, as the window's flags are.
 *
 * `HIDE_OVERLAY_WINDOWS` is a normal permission this library declares, so the app always has it; without it (a test's runtime, which
 * grants nothing) the window is left as it is rather than the screen failing, and `KonsistSpiralOverlaysTest` keeps the declaration.
 */
object OverlayWindow : OverlayHolds {
    private val holders = WeakHashMap<Window, MutableSet<Any>>()

    override fun hold(window: Window, holder: Any) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (window.context.checkSelfPermission(Manifest.permission.HIDE_OVERLAY_WINDOWS) != PackageManager.PERMISSION_GRANTED) {
            Timber.w("Overlays not hidden: HIDE_OVERLAY_WINDOWS isn't granted")
            return
        }
        holders.getOrPut(window) { mutableSetOf() } += holder
        window.setHideOverlayWindows(true)
    }

    override fun release(window: Window, holder: Any) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val held = holders[window] ?: return
        held -= holder
        if (held.isEmpty()) {
            holders.remove(window)
            window.setHideOverlayWindows(false)
        }
    }
}
