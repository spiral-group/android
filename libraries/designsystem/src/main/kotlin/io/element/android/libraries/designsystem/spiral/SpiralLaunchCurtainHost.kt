/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import android.content.Context
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.util.lerp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The hand-off's length: iOS's, for both apps (cold-start-research.md § 4, § 6). */
internal const val LAUNCH_HAND_OFF_MILLIS = 300

/** How much the tile grows as it fades over the chats. */
internal const val LAUNCH_FADE_SCALE = 1.1f

/** On-time frames in a row before the hand-off starts, and the longest it waits for them: iOS's (cold-start-research.md § 4). */
internal const val LAUNCH_STEADY_FRAMES = 3
internal const val LAUNCH_STEADY_CAP_MILLIS = 500L

/** Material's emphasized decelerate. */
private val emphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** The curtain's test tag. */
const val SPIRAL_LAUNCH_CURTAIN_TAG = "spiral_launch_curtain"

/** The tile's side in the image's: 96 of 152. */
private const val TILE_IN_IMAGE = 96f / 152f

/** The tile in the image's [bounds]: its middle, 96 of 152. */
internal fun tileIn(bounds: Rect): Rect {
    val size = bounds.size * TILE_IN_IMAGE
    return Rect(Offset(bounds.center.x - size.width / 2, bounds.center.y - size.height / 2), size)
}

/** A layer's scale and translation, about the tile's centre. */
internal data class LaunchMove(val scaleX: Float, val scaleY: Float, val translation: Offset)

/**
 * The tile's move into [target] at [progress] (0 to 1), both in the root's coordinates: at 1 the tile, scaled about its centre and
 * moved, is [target] exactly, so the start screen's own tile takes over where the moving one stops.
 */
internal fun launchMove(tile: Rect, target: Rect, progress: Float): LaunchMove = LaunchMove(
    scaleX = lerp(1f, target.width / tile.width, progress),
    scaleY = lerp(1f, target.height / tile.height, progress),
    translation = (target.center - tile.center) * progress,
)

/** How the cold start's logo leaves. */
internal enum class LaunchHandOff {
    /** Over the chats, or any screen other than the start screen: the tile fades and grows a little. */
    FadeAway,

    /** Into the start screen's own tile, which it lands on, while the canvas fades. */
    MoveIntoTarget,

    /** The system's animations are removed: a fade only, which their scale of 0 makes instant. */
    Crossfade,
}

/**
 * Whether the logo leaves now, and how. It stays while something beneath holds it (a logo screen, a screen not ready yet) and none of
 * the screens it hands off to said they are there; it never waits for anything else, so the hand-off starts when the content does.
 */
internal fun chooseLaunchHandOff(
    holders: Int,
    isContentReady: Boolean,
    hasTarget: Boolean,
    isReducedMotion: Boolean,
): LaunchHandOff? = when {
    !hasTarget && !isContentReady && holders > 0 -> null
    isReducedMotion -> LaunchHandOff.Crossfade
    hasTarget -> LaunchHandOff.MoveIntoTarget
    else -> LaunchHandOff.FadeAway
}

/**
 * The logo of a cold start (cold-start-research.md § 4). The system splash shows Spiral's tile on the canvas, and the activity's first
 * frame is this curtain: the same picture, over everything the app draws while it finds out which screen comes. One layer for the whole
 * start, so the owners of the logo beneath it (the migration check, the root's splash, the session's placeholder) take turns unseen and
 * the two transitions beneath don't each animate a tile. Only on the main thread.
 */
@Stable
class SpiralLaunchCurtain internal constructor() {
    /** What is composed beneath and keeps it: the [SpiralLogoScreen]s, and a screen it hands off to that isn't ready yet. */
    internal var holders by mutableIntStateOf(0)

    /** A screen it hands off to said it shows something: the chats, the closed app's page, a signed-out session's page. */
    internal var isContentReady by mutableStateOf(false)

    /** Where the start screen's tile is, in the root's coordinates. */
    internal var target: Rect? by mutableStateOf(null)

    internal var handOff: LaunchHandOff? by mutableStateOf(null)

    /** Whether it still draws. */
    var isOnScreen by mutableStateOf(true)
        internal set
}

/** The cold start's curtain, while the activity has one. */
@Suppress("CompositionLocalAllowlist") // Read by the logo screens and the screens it hands off to, wherever the launch's navigation puts them
val LocalSpiralLaunchCurtain = staticCompositionLocalOf<SpiralLaunchCurtain?> { null }

/**
 * Whether this activity was started by a launch, which the system shows its splash for: a cold or warm start, also after the process was
 * killed. Not when it is made anew for a configuration change: no splash came before it, so no logo either.
 */
@Composable
fun rememberIsLaunch(): Boolean {
    val activity = LocalActivity.current as? ComponentActivity
    return remember(activity) { activity != null && activity.lastNonConfigurationInstance == null }
}

/**
 * Draws [content] with the cold start's curtain over it when [isLaunch]; [content] gets the whole size, as the activity's own would.
 * While the curtain waits, what is beneath has no semantics at all, as iOS hides its content under its launch layer: TalkBack says the
 * window's title and nothing of a screen that isn't there yet. The curtain says nothing either, until a slow start reaches the wait
 * mark: then it says «Loading», once, and is silent again as soon as the screen beneath has come (1.0.5, operator 2026-12-13; iOS
 * says it at the same mark). From the hand-off on, the screen beneath is there again for TalkBack and its focus lands there.
 */
@Composable
fun SpiralLaunchCurtainHost(
    isLaunch: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val curtain = remember(isLaunch) { if (isLaunch) SpiralLaunchCurtain() else null }
    val isCurtainUp = curtain?.isOnScreen == true
    val isCurtainWaiting = curtain != null && curtain.isOnScreen && curtain.handOff == null
    CompositionLocalProvider(LocalSpiralLaunchCurtain provides curtain) {
        Box(modifier.fillMaxSize(), propagateMinConstraints = true) {
            Box(
                modifier = if (isCurtainWaiting) Modifier.clearAndSetSemantics {} else Modifier,
                propagateMinConstraints = true,
            ) {
                content()
            }
            if (curtain != null && isCurtainUp) LaunchCurtain(curtain)
        }
    }
}

/**
 * The start screen's tile, which the cold start's logo moves into: where it is, and hidden until the logo has landed on it, so that
 * there are never two tiles.
 */
fun Modifier.spiralLaunchTarget(curtain: SpiralLaunchCurtain?): Modifier = if (curtain == null) {
    this
} else {
    onGloballyPositioned { curtain.target = it.boundsInRoot() }
        .graphicsLayer { alpha = if (curtain.isOnScreen) 0f else 1f }
}

@Composable
private fun LaunchCurtain(curtain: SpiralLaunchCurtain) {
    val context = LocalContext.current
    val isReducedMotion = remember(context) { context.areAnimationsRemoved() }
    val view = LocalView.current
    val progress = remember { Animatable(0f) }
    val loading = stringResource(CommonStrings.common_loading)
    // Up from the wait mark until the screen beneath comes; never up again, so TalkBack hears it once
    var isSlowLaunch by remember { mutableStateOf(false) }
    // One hand-off per launch: a target that moves meanwhile is read at each frame of it
    LaunchedEffect(curtain) {
        val slowLaunch = launch {
            delay(timeToTheWaitMark())
            isSlowLaunch = true
        }
        val handOff = awaitHandOff(curtain, isReducedMotion)
        // The screen is on its way: «Loading» would only talk over it
        slowLaunch.cancel()
        isSlowLaunch = false
        // The screen beneath has just come and may still be building (the chats' rows): not over its janky frames
        if (!isReducedMotion) awaitSteadyFrames(frameNanos = view.frameNanos())
        curtain.handOff = handOff
        progress.animateTo(1f, tween(LAUNCH_HAND_OFF_MILLIS, easing = emphasizedDecelerate))
        curtain.isOnScreen = false
    }
    LaunchLogoLayer(
        handOff = curtain.handOff,
        progress = { progress.value },
        target = { curtain.target },
        // A polite live region whose words come at the mark: TalkBack says them without taking the focus
        modifier = Modifier.semantics {
            if (isSlowLaunch) {
                contentDescription = loading
                liveRegion = LiveRegionMode.Polite
            }
        },
    )
}

private suspend fun awaitHandOff(curtain: SpiralLaunchCurtain, isReducedMotion: Boolean): LaunchHandOff {
    fun choose() = chooseLaunchHandOff(
        holders = curtain.holders,
        isContentReady = curtain.isContentReady,
        hasTarget = curtain.target != null,
        isReducedMotion = isReducedMotion,
    )
    while (true) {
        val handOff = snapshotFlow { choose() }.filterNotNull().first()
        if (curtain.isContentReady || curtain.target != null) return handOff
        // No screen said it is there, only nothing holds it: a screen that stays so for two frames, not two owners taking turns
        repeat(2) { withFrameNanos {} }
        choose()?.let { return it }
    }
}

/** Waits for [LAUNCH_STEADY_FRAMES] frames in a row on time, or [LAUNCH_STEADY_CAP_MILLIS] at most. */
private suspend fun awaitSteadyFrames(frameNanos: Long) {
    val steady = SteadyFrames(frameNanos = frameNanos)
    do {
        val isOver = steady.onFrame(withFrameNanos { it })
    } while (!isOver)
}

/** A frame's length on the display that draws [this], 60 Hz when it isn't known. */
private fun View.frameNanos(): Long = (1_000_000_000 / (display?.refreshRate?.takeIf { it > 0f } ?: 60f)).toLong()

/**
 * Counts the frames as they come: done once [count] in a row came within one and a half frames of the one before, or [capMillis]
 * after the first, whichever is first. A frame is never taken as shorter than 60 Hz's: a 120 Hz panel may hand the app frames at 60
 * (an adaptive refresh idling), and those are on time.
 */
internal class SteadyFrames(
    private val frameNanos: Long,
    private val count: Int = LAUNCH_STEADY_FRAMES,
    private val capMillis: Long = LAUNCH_STEADY_CAP_MILLIS,
) {
    private var first = -1L
    private var last = -1L
    private var inRow = 0

    /** Whether the wait is over at the frame of [nanos]. */
    fun onFrame(nanos: Long): Boolean {
        if (first < 0) {
            first = nanos
        } else {
            inRow = if (nanos - last <= maxOf(frameNanos, FRAME_NANOS_60_HZ) * 3 / 2) inRow + 1 else 0
        }
        last = nanos
        return inRow >= count || nanos - first >= capMillis * 1_000_000
    }

    private companion object {
        const val FRAME_NANOS_60_HZ = 16_666_667L
    }
}

/** The system's "Remove animations": the animator duration scale at 0. */
private fun Context.areAnimationsRemoved(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * The curtain at a point of its hand-off: the canvas and the tile at the centre, as [SpiralLogoScreen] and the system splash draw them;
 * [handOff] `null` is before it, with the long wait's indicator.
 */
@Composable
internal fun LaunchLogoLayer(
    handOff: LaunchHandOff?,
    progress: () -> Float,
    target: () -> Rect?,
    modifier: Modifier = Modifier,
) {
    val canvas = ElementTheme.colors.bgCanvasDefault
    var tile by remember { mutableStateOf(Rect.Zero) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(SPIRAL_LAUNCH_CURTAIN_TAG)
            .drawBehind { drawRect(canvas, alpha = 1f - progress()) },
        contentAlignment = Alignment.Center,
    ) {
        SpiralEdgedLogo(
            modifier = Modifier
                // Before the layer, so its own move isn't in it; the tile is the middle of the image
                .onPlaced { tile = tileIn(it.boundsInRoot()) }
                .graphicsLayer {
                    val p = progress()
                    when (handOff) {
                        null -> Unit
                        LaunchHandOff.Crossfade -> alpha = 1f - p
                        LaunchHandOff.FadeAway -> {
                            alpha = 1f - p
                            scaleX = lerp(1f, LAUNCH_FADE_SCALE, p)
                            scaleY = scaleX
                        }
                        LaunchHandOff.MoveIntoTarget -> {
                            val to = target()
                            if (to != null && tile.width > 0f) {
                                val move = launchMove(tile = tile, target = to, progress = p)
                                scaleX = move.scaleX
                                scaleY = move.scaleY
                                translationX = move.translation.x
                                translationY = move.translation.y
                            }
                        }
                    }
                },
        )
        if (handOff == null) {
            SpiralLogoWaitIndicator()
        }
    }
}

@PreviewsDayNight
@Composable
internal fun LaunchLogoLayerPreview() = ElementPreview {
    LaunchLogoLayer(handOff = null, progress = { 0f }, target = { null })
}

@PreviewsDayNight
@Composable
internal fun LaunchLogoLayerFadeAwayPreview() = ElementPreview {
    LaunchLogoLayer(handOff = LaunchHandOff.FadeAway, progress = { 0.5f }, target = { null })
}
