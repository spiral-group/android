/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.element.android.libraries.androidutils.system.areAnimationsEnabled
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.PI
import kotlin.math.cos

internal const val TYPING_DOTS_TAG = "spiral_typing_dots"

private const val DOTS = 3

// The shape, until iOS sends its own numbers. In sp, so the dots grow with the text at 200 %.
private val DOT_SIZE = 4.sp
private val DOT_GAP = 2.sp
private val DOTS_TO_WORDS = 4.sp

/** One pass of the wave over the three dots. */
private const val CYCLE_MS = 1200

/** How far a dot fades between its turns; at its turn it is full. */
private const val DIM = 0.3f

/** A typing line's text without the «…» it ends in, which the dots in front of it stand for; any other text as it is. */
internal fun typingStem(text: String): String = when {
    text.endsWith("…") -> text.dropLast(1)
    text.endsWith("...") -> text.dropLast(3)
    else -> text
}

/**
 * How bright dot [index] is at [phase] (0 to 1) of the wave: each dot in turn, from the first in reading order, brightens to full
 * and fades back to [DIM], softly.
 */
internal fun waveAlpha(index: Int, phase: Float): Float {
    val since = ((phase - index.toFloat() / DOTS) % 1f + 1f) % 1f
    val lift = 0.5f * (1f + cos(2f * PI.toFloat() * since))
    return DIM + (1f - DIM) * lift
}

/** Where the centre of dot [index] is across dots [width] wide: the first dot is the first read, in either direction. */
internal fun dotCentreX(index: Int, width: Float, dot: Float, gap: Float, isRtl: Boolean): Float {
    val fromStart = index * (dot + gap) + dot / 2
    return if (isRtl) width - fromStart else fromStart
}

/**
 * Where the wave is, the one thing that moves. It is read only where the dots are drawn, in their own layer, so a frame redraws
 * three dots and recomposes nothing: not the header, not the dots.
 */
@Stable
internal class TypingDotsState(animated: Boolean) {
    private val phase = Animatable(0f)
    private var isMoving by mutableStateOf(animated)

    fun alpha(index: Int): Float = if (isMoving) waveAlpha(index, phase.value) else 1f

    /**
     * The wave, pass after pass, until cancelled, going on from where it last stopped. Endless, so it says so, as Compose's own
     * endless animations do.
     */
    suspend fun loop() {
        isMoving = true
        val policy = currentCoroutineContext()[InfiniteAnimationPolicy]
        if (policy == null) wave() else policy.onInfiniteOperation { wave() }
    }

    private suspend fun wave(): Nothing {
        phase.animateTo(1f, tween(((1f - phase.value) * CYCLE_MS).toInt(), easing = LinearEasing))
        while (true) {
            phase.snapTo(0f)
            phase.animateTo(1f, tween(CYCLE_MS, easing = LinearEasing))
        }
    }

    fun standStill() {
        isMoving = false
    }
}

/**
 * Whether the system's animations are on: the animator duration scale above 0 («Remove animations» sets it to 0). Followed while
 * the dots are shown, so turning it off with the chat on screen (split screen) stills them at once.
 */
@Composable
private fun animationsEnabled(): Boolean {
    val context = LocalContext.current
    val enabled = remember(context) { mutableStateOf(context.areAnimationsEnabled()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled.value = context.areAnimationsEnabled()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        // A change between the first read and the registration
        enabled.value = context.areAnimationsEnabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled.value
}

/**
 * The dots move only while the chat is started, so not with the screen off or the app in the background, and stop when the
 * typing line leaves. With the system's animations off they stand still, all three full; previews draw them still too.
 */
@Composable
internal fun rememberTypingDotsState(): TypingDotsState {
    val isPreview = LocalInspectionMode.current
    val isAnimated = !isPreview && animationsEnabled()
    val state = remember { TypingDotsState(animated = isAnimated) }
    if (!isPreview) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(state, lifecycle, isAnimated) {
            if (isAnimated) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { state.loop() } else state.standStill()
        }
    }
    return state
}

/**
 * Three small dots in front of the typing line's words, a soft wave running over them, as in Telegram. Their place has a fixed
 * size, the height of a line of [style], so the line never moves; they sit on the middle of its lowercase letters. They are
 * drawn, not written: TalkBack has no node for them and reads the line's words, once.
 */
@Composable
internal fun TypingDots(
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    state: TypingDotsState = rememberTypingDotsState(),
) {
    val density = LocalDensity.current
    val dot = with(density) { DOT_SIZE.toPx() }
    val gap = with(density) { DOT_GAP.toPx() }
    val measurer = rememberTextMeasurer()
    val line = remember(measurer, style, density) { measurer.measure("x", style, maxLines = 1) }
    val xMiddle = remember(line) { line.getPathForRange(0, 1).getBounds().center.y.takeIf { it > 0f } ?: line.size.height / 2f }
    Box(
        modifier = modifier
            .testTag(TYPING_DOTS_TAG)
            .padding(end = with(density) { DOTS_TO_WORDS.toDp() })
            .size(with(density) { DpSize((dot * DOTS + gap * (DOTS - 1)).toDp(), line.size.height.toDp()) })
            // Their own layer: a frame of the wave redraws the dots, not the header around them
            .graphicsLayer()
            .drawBehind {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                repeat(DOTS) { index ->
                    val center = Offset(dotCentreX(index, size.width, dot, gap, isRtl), xMiddle)
                    drawCircle(color = color, radius = dot / 2, center = center, alpha = state.alpha(index))
                }
            },
    )
}
