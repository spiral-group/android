/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.securebackup.impl.setup.views

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** Security baseline F8: the recovery key's screens (made, changed, entered) are kept out of screenshots, and only while shown. */
class RecoveryKeySecureScreenTest : RobolectricTest() {
    @Test
    fun `the recovery key keeps the window out of captures while it is shown`() {
        RecoveryKeyUserStory.entries.forEach { story ->
            runAndroidComposeUiTest<ComponentActivity> {
                var shown by mutableStateOf(true)
                setContent {
                    if (shown) {
                        RecoveryKeyView(
                            state = aRecoveryKeyViewState(recoveryKeyUserStory = story, formattedRecoveryKey = A_FORMATTED_RECOVERY_KEY),
                            onClick = {},
                            recoveryKey = rememberTextFieldState(A_FORMATTED_RECOVERY_KEY),
                            onSubmit = {},
                            toggleRecoveryKeyVisibility = {},
                        )
                    }
                }
                waitForIdle()
                assertWithMessage("$story shown").that(activity!!.isSecure()).isTrue()
                shown = false
                waitForIdle()
                assertWithMessage("$story gone").that(activity!!.isSecure()).isFalse()
            }
        }
    }
}

private fun ComponentActivity.isSecure() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
