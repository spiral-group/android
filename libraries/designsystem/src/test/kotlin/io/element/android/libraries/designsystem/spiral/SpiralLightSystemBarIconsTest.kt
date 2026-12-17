/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.spiral

import android.graphics.Color
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The blue screens' light icons on a real window (A12-3): only the icons change, and the theme's come back after the last one. */
class SpiralLightSystemBarIconsTest : RobolectricTest() {
    // API 26 is cached for Robolectric here and takes the same edge-to-edge path as 27 and 28 (a scrim colour, not a contrast flag)
    @Config(sdk = [26])
    @Test
    fun `before Android 10 the navigation bar keeps the theme's transparent colour after the last blue screen`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val window = activity!!.window
            // As MainActivity does before its content: the default edge-to-edge, with its light scrim
            activity!!.enableEdgeToEdge()
            val screens = mutableIntStateOf(1)
            setContent {
                ElementTheme(theme = Theme.Light) {
                    if (screens.intValue > 0) SpiralLightSystemBarIcons()
                }
            }
            waitForIdle()
            assertThat(window.navigationBarColor).isEqualTo(Color.TRANSPARENT)
            screens.intValue = 0
            settle()
            assertThat(window.navigationBarColor).isEqualTo(Color.TRANSPARENT)
        }

    // Before Android 10 the theme's edge-to-edge paints the status bar in the canvas colour, a strip over the blue
    @Config(sdk = [26])
    @Test
    fun `before Android 10 the status bar is transparent over the blue screens, and the theme's colour comes back after the last`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val window = activity!!.window
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            activity!!.enableEdgeToEdge()
            val screen = mutableIntStateOf(0)
            setContent {
                ElementTheme(theme = Theme.Light) {
                    key(screen.intValue) { if (screen.intValue > 0) SpiralLightSystemBarIcons() }
                }
            }
            settle()
            val themeColor = window.statusBarColor
            assertThat(themeColor).isNotEqualTo(Color.TRANSPARENT)
            screen.intValue = 1
            settle()
            assertThat(window.statusBarColor).isEqualTo(Color.TRANSPARENT)
            assertThat(controller.isAppearanceLightStatusBars).isFalse()
            // The splash hands over to the start screen: the second one must not take the first one's transparent for the theme's
            screen.intValue = 2
            settle()
            assertThat(window.statusBarColor).isEqualTo(Color.TRANSPARENT)
            screen.intValue = 0
            settle()
            assertThat(window.statusBarColor).isEqualTo(themeColor)
            assertThat(controller.isAppearanceLightStatusBars).isTrue()
        }

    // The theme runs its edge-to-edge again on a theme change, painting the strip back; the blue screen must clear it again
    @Config(sdk = [26])
    @Test
    fun `before Android 10 a theme change under a blue screen keeps the bar transparent, and the new theme's colour comes back`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val window = activity!!.window
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            activity!!.enableEdgeToEdge()
            val theme = mutableStateOf(Theme.Dark)
            val screen = mutableIntStateOf(0)
            setContent {
                ElementTheme(theme = theme.value) {
                    if (screen.intValue > 0) SpiralLightSystemBarIcons()
                }
            }
            settle()
            val darkColor = window.statusBarColor
            theme.value = Theme.Light
            settle()
            assertThat(window.statusBarColor).isNotEqualTo(darkColor)
            screen.intValue = 1
            settle()
            theme.value = Theme.Dark
            settle()
            assertThat(window.statusBarColor).isEqualTo(Color.TRANSPARENT)
            assertThat(controller.isAppearanceLightStatusBars).isFalse()
            screen.intValue = 0
            settle()
            assertThat(window.statusBarColor).isEqualTo(darkColor)
            assertThat(controller.isAppearanceLightStatusBars).isFalse()
        }

    @Test
    fun `a blue screen handing over to another keeps light icons, and the theme's come back after the last`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val window = activity!!.window
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            val screen = mutableIntStateOf(1)
            setContent {
                ElementTheme(theme = Theme.Light) {
                    // A new key: the old screen goes and a new one comes, as a node replaces another
                    key(screen.intValue) { if (screen.intValue > 0) SpiralLightSystemBarIcons() }
                }
            }
            settle()
            assertThat(controller.isAppearanceLightStatusBars).isFalse()
            screen.intValue = 2
            settle()
            assertThat(controller.isAppearanceLightStatusBars).isFalse()
            assertThat(controller.isAppearanceLightNavigationBars).isFalse()
            screen.intValue = 0
            settle()
            assertThat(controller.isAppearanceLightStatusBars).isTrue()
        }

    /** Every frame and posted message done, so a restore that waits a frame has run. */
    private fun AndroidComposeUiTest<ComponentActivity>.settle() {
        repeat(3) {
            waitForIdle()
            mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
        }
        waitForIdle()
    }
}
