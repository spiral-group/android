/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsLight
import kotlinx.coroutines.delay

/**
 * The call's colours (iOS `NativeCallSurface`): a soft blue-lilac wash that the ink and the controls read on, light and
 * dark. The red of hanging up and the green of answering are iOS's.
 */
@Immutable
data class CallColors(
    private val top: Color,
    private val bottom: Color,
    /** The controls' pill and the round buttons at rest. */
    val control: Color,
    val controlOn: Color,
    val controlIcon: Color,
    val controlIconOn: Color,
    val ink: Color,
    val secondaryInk: Color,
    /** The mark of what failed. The words beside it are in [ink]: on the dark control this red is too faint for them. */
    val critical: Color,
) {
    val background: Brush = Brush.verticalGradient(listOf(top, bottom))
    val hangUp: Color = Color(0xFFD14545) // raw: iOS's end-call red
    val answer: Color = Color(0xFF287D56) // raw: iOS's answer green
    val onSolid: Color = Color.White // raw: white on the red and the green, which no token has

    /** What parts small faces that overlap. */
    val faceEdge: Color = Color(0xB3101318) // raw: near-black over any ground of a call

    companion object {
        val light = CallColors(
            top = Color(0xFFB3C1D6), // raw: iOS's call wash
            bottom = Color(0xFFACB3DC), // raw: iOS's call wash
            control = Color(0xFFE3E7F2), // raw: iOS's call controls
            controlOn = Color(0xFF1B1D22), // raw: iOS's call controls
            controlIcon = Color(0xFF1B1D22), // raw: iOS's call ink
            controlIconOn = Color(0xFFFFFFFF), // raw: iOS's call controls
            ink = Color(0xFF1B1D22), // raw: iOS's call ink
            secondaryInk = Color(0xFF2E3442), // raw: iOS's call ink
            critical = spiralCompoundColorsLight.iconCriticalPrimary,
        )
        val dark = CallColors(
            top = Color(0xFF1E2638), // raw: iOS's call wash, dark
            bottom = Color(0xFF262C52), // raw: iOS's call wash, dark
            control = Color(0xFF353C52), // raw: iOS's call controls, dark
            controlOn = Color(0xFFEDEFF5), // raw: iOS's call controls, dark
            controlIcon = Color(0xFFEDEFF5), // raw: iOS's call ink, dark
            controlIconOn = Color(0xFF1B1D22), // raw: iOS's call controls, dark
            ink = Color(0xFFF2F3F7), // raw: iOS's call ink, dark
            secondaryInk = Color(0xFFC9CEDB), // raw: iOS's call ink, dark
            critical = spiralCompoundColorsDark.iconCriticalPrimary,
        )
    }
}

/** A video call is always dark, as iOS's: the picture reads best on it, light theme or not. */
@Suppress("CompositionLocalAllowlist") // The call's two looks, chosen once at the screen's top; passing them down every call composable would be noise
val LocalCallColors = staticCompositionLocalOf<CallColors?> { null }

@Composable
fun callColors(): CallColors {
    val chosen = LocalCallColors.current
    if (chosen != null) return chosen
    return if (ElementTheme.isLightTheme) CallColors.light else CallColors.dark
}

/** What a voice and a new language's dot are drawn in: the accent, the dark theme's on a video call, which is dark in the light theme too. */
@Composable
fun callVoiceColor(): Color =
    if (LocalCallColors.current === CallColors.dark) spiralCompoundColorsDark.iconAccentPrimary else ElementTheme.colors.iconAccentPrimary

/** A call's length as a clock: 4:12, 1:04:12. */
fun formatCallDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}

/** [elapsedRealtime] now, ticking on each whole second since [start]: a call's timer. */
@Composable
fun tickingNow(start: Long, elapsedRealtime: () -> Long): Long {
    val clock by rememberUpdatedState(elapsedRealtime)
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(start) {
        while (true) {
            now = clock()
            delay(1_000L - (now - start) % 1_000L)
        }
    }
    return now
}
