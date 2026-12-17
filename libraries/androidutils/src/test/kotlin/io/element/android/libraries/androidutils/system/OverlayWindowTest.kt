/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.system

import android.Manifest
import android.app.Activity
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Security baseline F13: overlays are hidden while anything holds the window, from Android 12; nothing is done below. */
class OverlayWindowTest : RobolectricTest() {
    private lateinit var window: Window

    @Before
    fun setUp() {
        // A normal permission, granted at install from the library's manifest
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        window = Robolectric.buildActivity(Activity::class.java).setup().get().window
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `overlays are hidden while anything holds the window and shown again when the last one lets go`() {
        val approval = Any()
        val consent = Any()
        assertThat(window.hidesOverlays()).isFalse()
        OverlayWindow.hold(window, approval)
        OverlayWindow.hold(window, consent)
        assertThat(window.hidesOverlays()).isTrue()
        // One screen leaving keeps the other's hold
        OverlayWindow.release(window, approval)
        assertThat(window.hidesOverlays()).isTrue()
        OverlayWindow.release(window, consent)
        assertThat(window.hidesOverlays()).isFalse()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `a release by something that holds nothing changes nothing`() {
        val approval = Any()
        OverlayWindow.hold(window, approval)
        OverlayWindow.release(window, Any())
        assertThat(window.hidesOverlays()).isTrue()
        OverlayWindow.release(window, approval)
        assertThat(window.hidesOverlays()).isFalse()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `without the grant the window is left as it is, and the screen doesn't fail`() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).denyPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val approval = Any()
        OverlayWindow.hold(window, approval)
        assertThat(window.hidesOverlays()).isFalse()
        OverlayWindow.release(window, approval)
        assertThat(window.hidesOverlays()).isFalse()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 the window is left alone`() {
        val before = window.attributes.privateFlags()
        OverlayWindow.hold(window, Any())
        assertThat(window.attributes.privateFlags()).isEqualTo(before)
    }
}

/** `SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS`, which `setHideOverlayWindows` sets; both hidden from the SDK's stubs. */
private fun Window.hidesOverlays(): Boolean {
    val flag = WindowManager.LayoutParams::class.java.getField("SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS").getInt(null)
    return attributes.privateFlags() and flag != 0
}

private fun WindowManager.LayoutParams.privateFlags(): Int = WindowManager.LayoutParams::class.java.getField("privateFlags").getInt(this)
