/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Security baseline F13 on a dialog whose confirming button takes no modifier: the dialog itself drops the obscured touch and says why. */
@Config(sdk = [Build.VERSION_CODES.R])
class ObscuredTouchConfirmationDialogTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `an obscured tap on the confirming button submits nothing and says why, and a clear one submits`() {
        var submits = 0
        rule.setContent {
            Dialog(onSubmitClick = { submits++ })
        }
        rule.waitForIdle()
        tapConfirm(MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertThat(submits).isEqualTo(0)
        message().assertIsDisplayed()
        tapConfirm(0)
        assertThat(submits).isEqualTo(1)
        message().assertDoesNotExist()
    }

    @Test
    fun `a dialog that closes takes its reason with it, so the next one opens without it`() {
        var isOpen by mutableStateOf(true)
        rule.setContent {
            // As the invitation offer: the notice is the screen's, the dialog comes and goes
            val notice = rememberObscuredTouchNotice()
            if (isOpen) {
                Dialog(notice = notice)
            }
        }
        rule.waitForIdle()
        tapConfirm(MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        message().assertIsDisplayed()
        isOpen = false
        rule.waitForIdle()
        isOpen = true
        rule.waitForIdle()
        message().assertDoesNotExist()
    }

    @Test
    fun `words longer than the dialog scroll, and the reason is brought into view as it shows while the buttons stay`() {
        // One line each: Robolectric draws no glyphs, so only line breaks make words taller than the dialog
        rule.setContent { Dialog(content = List(200) { "Spiral keeps one invitation." }.joinToString("\n")) }
        rule.waitForIdle()
        val confirm = rule.onNodeWithTag(TestTags.dialogPositive.value).getBoundsInRoot()
        tapConfirm(MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        message().assertIsDisplayed()
        assertThat(rule.onNodeWithTag(TestTags.dialogPositive.value).getBoundsInRoot()).isEqualTo(confirm)
    }

    @Composable
    private fun Dialog(
        content: String = "Open it?",
        onSubmitClick: () -> Unit = {},
        notice: ObscuredTouchNotice = rememberObscuredTouchNotice(),
    ) =
        ObscuredTouchConfirmationDialog(
            content = content,
            submitText = "Open",
            cancelText = "Keep",
            onSubmitClick = onSubmitClick,
            onDismiss = {},
            notice = notice,
        )

    private fun message() = rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true)

    /** A tap in the middle of the confirming button, through the dialog's own window, with the window flags [flags]. */
    private fun tapConfirm(flags: Int) {
        val bounds = rule.onNodeWithTag(TestTags.dialogPositive.value).fetchSemanticsNode().boundsInWindow
        val root = ShadowDialog.getLatestDialog().window!!.decorView
        val start = SystemClock.uptimeMillis()
        rule.runOnUiThread {
            root.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, flags, start, start, bounds.center.x, bounds.center.y))
            root.dispatchTouchEvent(event(MotionEvent.ACTION_UP, flags, start, start + 50, bounds.center.x, bounds.center.y))
        }
        rule.waitForIdle()
    }

    private fun event(action: Int, flags: Int, downTime: Long, eventTime: Long, x: Float, y: Float): MotionEvent {
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            arrayOf(properties),
            arrayOf(coords),
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            flags,
        )
    }
}
