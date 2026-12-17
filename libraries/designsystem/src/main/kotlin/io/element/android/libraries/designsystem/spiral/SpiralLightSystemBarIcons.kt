/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.element.android.compound.theme.ElementTheme
import java.util.WeakHashMap

/**
 * Light system bar icons for as long as the start screen's blue is drawn (the start screen, the cold start's splash), in both themes.
 * From Android 10 only the icons' appearance changes: the theme's edge-to-edge makes the bars transparent. Before it, the theme's
 * edge-to-edge paints the status bar in the canvas colour, a light or dark strip over the blue; that bar is made transparent too, and
 * the theme's colour comes back with its icons.
 *
 * The theme sets the icons again whenever its edge-to-edge runs (theme, colours), and so does this, after it, keyed the same way. Two
 * blue screens hand over to each other (the splash to the root's splash, that to the start screen): the theme's icons come back only
 * when no blue screen is left after the next frame, so a handover shows no flash of them.
 */
@Composable
fun SpiralLightSystemBarIcons() {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    val isLightTheme = ElementTheme.isLightTheme
    // What ElementTheme's edge-to-edge is keyed on: its theme and its colour scheme
    val colorScheme = MaterialTheme.colorScheme
    LaunchedEffect(window, view, isLightTheme, colorScheme) {
        val screens = blueScreens(window)
        screens.isLightTheme = isLightTheme
        lightIcons(window, view, isLight = false)
        transparentStatusBar(window, screens)
    }
    DisposableEffect(window, view) {
        val screens = blueScreens(window)
        screens.add()
        onDispose {
            screens.remove(afterNextFrame = { action -> view.postOnAnimation { view.post(action) } }) {
                lightIcons(window, view, isLight = screens.isLightTheme)
                themeStatusBar(window, screens)
            }
        }
    }
}

/** Whether the bars' icons are drawn for a light background (dark icons), as the theme does in its light theme. */
private fun lightIcons(window: Window, view: View, isLight: Boolean) {
    WindowCompat.getInsetsController(window, view).run {
        isAppearanceLightStatusBars = isLight
        isAppearanceLightNavigationBars = isLight
    }
}

/**
 * Before Android 10, the status bar without the theme's colour, which is kept to come back. The theme sets its colour again whenever
 * its edge-to-edge runs, so a colour other than transparent is always the theme's, never one a blue screen before set.
 */
@Suppress("DEPRECATION") // Window.statusBarColor: what the theme's edge-to-edge sets before Android 10
private fun transparentStatusBar(window: Window, screens: BlueScreens) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
    if (window.statusBarColor != Color.TRANSPARENT) screens.themeStatusBarColor = window.statusBarColor
    window.statusBarColor = Color.TRANSPARENT
}

/** Before Android 10, the theme's status bar colour back, once no blue screen is left. */
@Suppress("DEPRECATION") // Window.statusBarColor: what the theme's edge-to-edge sets before Android 10
private fun themeStatusBar(window: Window, screens: BlueScreens) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
    screens.themeStatusBarColor?.let { window.statusBarColor = it }
}

private fun blueScreens(window: Window): BlueScreens = blueScreensByWindow.getOrPut(window) { BlueScreens() }

/** The blue screens of each window; touched on the main thread only. */
private val blueScreensByWindow = WeakHashMap<Window, BlueScreens>()

/**
 * How many blue screens a window draws now. The theme's icons come back once none is left after the next frame, not at once: a screen
 * that replaces another is remembered after the old one is disposed.
 */
internal class BlueScreens {
    var count = 0
        private set

    /** The theme the last blue screen was drawn in, whose icons come back. */
    var isLightTheme = true

    /** Before Android 10, the status bar colour the theme painted under the blue, which comes back after the last blue screen. */
    var themeStatusBarColor: Int? = null

    fun add() {
        count++
    }

    fun remove(afterNextFrame: (() -> Unit) -> Unit, restore: () -> Unit) {
        if (--count > 0) return
        afterNextFrame { if (count == 0) restore() }
    }
}
