/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.system.OverlayHolds
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Security baseline F13: the screen hides overlays while shown, and below Android 12 its confirming button drops obscured touches. */
class HideOverlaysTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class FakeOverlayHolds : OverlayHolds {
        val held = mutableSetOf<Any>()
        var holds = 0
        var releases = 0

        override fun hold(window: Window, holder: Any) {
            holds++
            held += holder
        }

        override fun release(window: Window, holder: Any) {
            releases++
            held -= holder
        }
    }

    @Test
    fun `overlays are held while the screen is shown and released when it goes`() {
        val fake = FakeOverlayHolds()
        var shown by mutableStateOf(true)
        rule.setContent { if (shown) HideOverlays(fake) }
        rule.waitForIdle()
        assertThat(fake.held).hasSize(1)
        shown = false
        rule.waitForIdle()
        assertThat(fake.held).isEmpty()
        assertThat(fake.releases).isEqualTo(1)
    }

    @Test
    fun `a configuration change the activity handles keeps the one hold, and an activity made again holds again`() {
        val fake = FakeOverlayHolds()
        var configuration by mutableStateOf(Configuration().apply { orientation = Configuration.ORIENTATION_PORTRAIT })
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration) { HideOverlays(fake) }
        }
        rule.waitForIdle()
        // Rotation, size and night mode are handled by the app's activity: the screen stays, and so does its hold
        configuration = Configuration().apply { orientation = Configuration.ORIENTATION_LANDSCAPE }
        rule.waitForIdle()
        assertThat(fake.holds).isEqualTo(1)
        assertThat(fake.releases).isEqualTo(0)
        // Anything else makes the activity again: the old screen lets go and the new one holds
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertThat(fake.holds).isEqualTo(2)
        assertThat(fake.releases).isEqualTo(1)
        assertThat(fake.held).hasSize(1)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 a touch through another window is dropped, wholly or partly obscured, and a clear one taps`() {
        var taps = 0
        rule.setContent { Box(Modifier.fillMaxSize().dropObscuredTouches(rememberObscuredTouchNotice()).clickable { taps++ }) }
        rule.waitForIdle()
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        tap(down = MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        // Each event is checked, as a view does: an overlay that comes between the press and the lift drops it too
        tap(down = 0, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertThat(taps).isEqualTo(0)
        tap(down = 0, up = 0)
        assertThat(taps).isEqualTo(1)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 a dropped gesture says why inside the window, never in a toast, and a clear tap says nothing`() {
        var taps = 0
        setGuardedButton { taps++ }
        tap(down = 0, up = 0)
        assertThat(taps).isEqualTo(1)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertDoesNotExist()
        // Both events of the gesture are dropped; the reason shows in the screen, and no toast (another window) covers the button
        tap(down = MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        assertThat(taps).isEqualTo(1)
        rule.onNodeWithText(rule.activity.getString(SpiralStrings.common_touch_obscured_by_app)).assertIsDisplayed()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 the next touch that goes through taps and clears the reason`() {
        var taps = 0
        setGuardedButton { taps++ }
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertIsDisplayed()
        tap(down = 0, up = 0)
        assertThat(taps).isEqualTo(1)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertDoesNotExist()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 the reason goes by itself after a few seconds`() {
        setGuardedButton {}
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertIsDisplayed()
        rule.mainClock.advanceTimeBy(OBSCURED_TOUCH_MESSAGE_DURATION.inWholeMilliseconds + 1_000)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 a dropped gesture while the reason shows gives it its few seconds again`() {
        setGuardedButton {}
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        rule.mainClock.advanceTimeBy(3_000)
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        // Past the first drop's five seconds, within the second's
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertIsDisplayed()
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below Android 12 the reason's place is held while it is hidden, so the button doesn't move when it shows`() {
        setGuardedButton {}
        val before = rule.onNodeWithTag(GUARDED).getBoundsInRoot()
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag(TestTags.spiralObscuredTouchMessage.value, useUnmergedTree = true).assertIsDisplayed()
        assertThat(rule.onNodeWithTag(GUARDED).getBoundsInRoot()).isEqualTo(before)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `the reason is a polite live region, read as it comes`() {
        setGuardedButton {}
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        rule.onNode(
            hasText(rule.activity.getString(SpiralStrings.common_touch_obscured_by_app)) and
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        ).assertExists()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `from Android 12 the reason has no place in the screen at all`() {
        setGuardedButton {}
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertCountEquals(0)
    }

    /** A protected button filling the window, with its reason above it, as the screens place it. */
    private fun setGuardedButton(onClick: () -> Unit) {
        rule.setContent {
            val notice = rememberObscuredTouchNotice()
            Column(Modifier.fillMaxSize()) {
                ObscuredTouchMessage(notice)
                Box(Modifier.fillMaxWidth().weight(1f).dropObscuredTouches(notice).clickable(onClick = onClick).testTag(GUARDED))
            }
        }
        rule.waitForIdle()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `on a dialog's content the filter drops an obscured touch on the button inside it`() {
        var taps = 0
        rule.setContent {
            // As on a dialog whose buttons take no modifier: the filter on their parent
            Box(Modifier.fillMaxSize().dropObscuredTouches(rememberObscuredTouchNotice())) {
                Button(onClick = { taps++ }, modifier = Modifier.fillMaxSize()) { Text("Open") }
            }
        }
        rule.waitForIdle()
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertThat(taps).isEqualTo(0)
        tap(down = 0, up = 0)
        assertThat(taps).isEqualTo(1)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `from Android 12 the button takes every touch, as overlays are hidden and an accessibility overlay must let the person tap`() {
        var taps = 0
        rule.setContent { Box(Modifier.fillMaxSize().dropObscuredTouches(rememberObscuredTouchNotice()).clickable { taps++ }) }
        rule.waitForIdle()
        tap(down = MotionEvent.FLAG_WINDOW_IS_OBSCURED, up = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertThat(taps).isEqualTo(1)
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `an event is obscured when another window covers it wholly or in part`() {
        assertThat(event(MotionEvent.ACTION_DOWN, MotionEvent.FLAG_WINDOW_IS_OBSCURED).isObscured()).isTrue()
        assertThat(event(MotionEvent.ACTION_DOWN, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED).isObscured()).isTrue()
        assertThat(event(MotionEvent.ACTION_DOWN, 0).isObscured()).isFalse()
    }

    private fun tap(down: Int, up: Int) {
        val root = rule.activity.window.decorView
        val start = SystemClock.uptimeMillis()
        rule.runOnUiThread {
            root.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, down, downTime = start, eventTime = start))
            root.dispatchTouchEvent(event(MotionEvent.ACTION_UP, up, downTime = start, eventTime = start + 50))
        }
        rule.waitForIdle()
    }

    private fun event(action: Int, flags: Int, downTime: Long = 0, eventTime: Long = 0): MotionEvent {
        val root = rule.activity.window.decorView
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            x = root.width / 2f
            y = root.height / 2f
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

    private companion object {
        const val GUARDED = "guarded"
    }
}
