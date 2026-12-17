/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.lockscreen.impl.secure

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.lockscreen.impl.setup.pin.SetupPinView
import io.element.android.features.lockscreen.impl.setup.pin.aSetupPinState
import io.element.android.features.lockscreen.impl.unlock.PinUnlockView
import io.element.android.features.lockscreen.impl.unlock.aPinUnlockState
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** Security baseline F8: the PIN's setup and entry are kept out of screenshots, and only while shown. */
class PinSecureScreenTest : RobolectricTest() {
    @Test
    fun `setting up a PIN keeps the window out of captures while it is shown`() = assertSecureWhileShown("setup") {
        SetupPinView(state = aSetupPinState(), onBackClick = {})
    }

    @Test
    fun `entering the PIN keeps the window out of captures while it is shown`() = assertSecureWhileShown("unlock") {
        PinUnlockView(state = aPinUnlockState(), isInAppUnlock = true, onCancel = {})
    }

    private fun assertSecureWhileShown(name: String, screen: @Composable () -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf(true)
        setContent {
            if (shown) screen()
        }
        waitForIdle()
        assertWithMessage("$name shown").that(activity!!.isSecure()).isTrue()
        shown = false
        waitForIdle()
        assertWithMessage("$name gone").that(activity!!.isSecure()).isFalse()
    }
}

private fun ComponentActivity.isSecure() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
