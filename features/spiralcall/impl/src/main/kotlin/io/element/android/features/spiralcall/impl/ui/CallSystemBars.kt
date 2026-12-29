/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.element.android.compound.theme.ElementTheme

/**
 * The clock and the battery over the call, and Android's own buttons under it, light on a dark call in the light theme too: a call with a
 * picture is dark in both. Inside the theme, whose own word on the bars comes first and knows only the theme. The theme says it again
 * whenever its edge-to-edge runs, as when the app's chosen theme is read a moment after the page came: so does this, after it, keyed the
 * same way (`SpiralLightSystemBarIcons`). A page opened on a call that has its picture already has no later change to put it right.
 */
@Composable
internal fun CallSystemBars(isCallDark: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity
    val isLightTheme = ElementTheme.isLightTheme
    // What ElementTheme's edge-to-edge is keyed on: its theme and its colour scheme, a new one each time
    val colorScheme = MaterialTheme.colorScheme
    LaunchedEffect(activity, isCallDark, isLightTheme, colorScheme) {
        val style = if (isCallDark || !isLightTheme) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        activity?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
