/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.system

import android.app.Activity
import android.view.Window
import android.view.WindowManager
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Robolectric

class SecureWindowTest : RobolectricTest() {
    private val window: Window = Robolectric.buildActivity(Activity::class.java).setup().get().window

    private fun isSecure() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun `the flag is set while anything holds it and cleared when the last one lets go`() {
        val screen = Any()
        val appLock = Any()
        assertThat(isSecure()).isFalse()
        SecureWindow.hold(window, screen)
        SecureWindow.hold(window, appLock)
        assertThat(isSecure()).isTrue()
        // A secret's screen leaving keeps the app lock's flag (a PIN set on Android 12 and below)
        SecureWindow.release(window, screen)
        assertThat(isSecure()).isTrue()
        SecureWindow.release(window, appLock)
        assertThat(isSecure()).isFalse()
    }

    @Test
    fun `a release by something that holds nothing changes nothing`() {
        val screen = Any()
        SecureWindow.hold(window, screen)
        SecureWindow.release(window, Any())
        assertThat(isSecure()).isTrue()
        SecureWindow.release(window, screen)
        assertThat(isSecure()).isFalse()
    }
}
