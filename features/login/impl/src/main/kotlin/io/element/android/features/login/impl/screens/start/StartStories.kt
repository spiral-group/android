/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.login.impl.screens.start.StartStoryClock.PauseReason
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.designsystem.spiral.SparkImage
import io.element.android.libraries.designsystem.spiral.SpiralStartColors
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val storyTopSpace = 24.dp
private val sparkTopSpace = 12.dp
private val minimumSparkSize = 96.dp
private val maximumSparkSize = 320.dp
private val maximumSparkSizeAtLargeFont = 160.dp

/** iOS gives more room to the words above its xxLarge. */
private const val LARGE_FONT_SCALE = 1.35f

/** iOS's `spring(duration: 0.4, bounce: 0)`. */
private val slideSpring = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 247f)
private val slideOffsetSpring = spring<IntOffset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 247f)
private val slideOffset = 24.dp

private val focusRingOutset = 8.dp

/**
 * The bars of the stories. The clock's ticks draw them again and compose nothing.
 */
@Composable
internal fun StartStoryBars(
    index: Int,
    clock: StartStoryClock,
    colors: SpiralStartColors,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .drawBehind {
                val count = StartSlide.entries.size
                val gap = 4.dp.toPx()
                val barWidth = (size.width - gap * (count - 1)) / count
                val radius = CornerRadius(size.height / 2)
                repeat(count) { bar ->
                    val start = bar * (barWidth + gap)
                    fun left(width: Float) = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start
                    drawRoundRect(colors.faintBar, Offset(left(barWidth), 0f), Size(barWidth, size.height), radius)
                    val filled = when {
                        bar < index -> 1f
                        bar == index -> clock.progress
                        else -> 0f
                    }
                    if (filled > 0f) {
                        // Never narrower than it is round
                        val width = (barWidth * filled).coerceAtLeast(size.height)
                        drawRoundRect(colors.text, Offset(left(width), 0f), Size(width, size.height), radius)
                    }
                }
            }
    )
}

/**
 * A slide: what Spiral does, in words and with Spark. It is at least as high as asked for, and then Spark has what the words leave.
 * A tap on the trailing two thirds goes on and on the leading third goes back, and a hold stops the time.
 */
@Composable
internal fun StartStory(
    index: Int,
    onIndexChange: (Int) -> Unit,
    clock: StartStoryClock,
    colors: SpiralStartColors,
    modifier: Modifier = Modifier,
) {
    val isReduceMotion = isReduceMotion()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var isHeld by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    val count = StartSlide.entries.size
    val show by rememberUpdatedState { newIndex: Int -> onIndexChange(wrappedIndex(newIndex, count)) }
    val currentIndex by rememberUpdatedState(index)
    val slide = StartSlide.entries[index]
    val description = "${stringResource(slide.title)}\n${stringResource(slide.subtitle)}"
    val position = stringResource(SpiralStrings.a11y_start_slides_position, index + 1, count)

    StartStoryPauses(clock = clock, isReduceMotion = isReduceMotion)
    LaunchedEffect(clock, index) {
        clock.restart()
        while (true) {
            delay(StartStoryClock.TICK)
            if (clock.tick()) {
                show(index + 1)
                break
            }
        }
    }

    Layout(
        modifier = modifier
            .pointerInput(isRtl) {
                detectStoryGestures(
                    isRtl = isRtl,
                    onTouch = { clock.setPaused(PauseReason.Touch, it) },
                    onHold = { isHeld = it },
                    onStep = { show(currentIndex + it) },
                )
            }
            .onFocusChanged {
                isFocused = it.isFocused
                clock.setPaused(PauseReason.KeyboardFocus, it.isFocused)
            }
            .onKeyEvent { event ->
                val forward = if (isRtl) Key.DirectionLeft else Key.DirectionRight
                val backward = if (isRtl) Key.DirectionRight else Key.DirectionLeft
                val step = when (event.key) {
                    forward -> 1
                    backward -> -1
                    else -> null
                }
                if (step != null && event.type == KeyEventType.KeyDown) show(currentIndex + step)
                step != null
            }
            .drawBehind {
                if (isFocused) {
                    val outset = focusRingOutset.toPx()
                    drawRoundRect(
                        color = colors.text,
                        topLeft = Offset(-outset, 0f),
                        size = Size(size.width + outset * 2, size.height),
                        cornerRadius = CornerRadius(SpiralRadius.block.toPx()),
                        style = Stroke(2.dp.toPx()),
                    )
                }
            }
            .focusable()
            // One element whose value a screen reader changes
            .clearAndSetSemantics {
                heading()
                contentDescription = description
                stateDescription = position
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..(count - 1).toFloat(), steps = count - 2)
                setProgress { value ->
                    val newIndex = value.roundToInt().coerceIn(0, count - 1)
                    (newIndex != currentIndex).also { if (it) show(newIndex) }
                }
            },
        content = {
            StartSlideText(index = index, isReduceMotion = isReduceMotion, colors = colors)
            StartSlideSpark(spark = slide.spark, isHeld = isHeld, isReduceMotion = isReduceMotion)
        },
    ) { (text, spark), constraints ->
        val textPlaceable = text.measure(constraints.copy(minHeight = 0))
        val sparkTop = storyTopSpace.roundToPx() + textPlaceable.height + sparkTopSpace.roundToPx()
        val sparkHeight = (constraints.minHeight - sparkTop).coerceAtLeast(minimumSparkSize.roundToPx())
        val sparkPlaceable = spark.measure(constraints.copy(minHeight = sparkHeight, maxHeight = sparkHeight))
        layout(constraints.maxWidth, constraints.constrainHeight(sparkTop + sparkHeight)) {
            textPlaceable.placeRelative(0, storyTopSpace.roundToPx())
            sparkPlaceable.placeRelative(0, sparkTop)
        }
    }
}

/** As high as the highest slide in this language, at this size and width, so that nothing under it moves with the slides. */
@Composable
private fun StartSlideText(
    index: Int,
    isReduceMotion: Boolean,
    colors: SpiralStartColors,
) {
    Layout(
        content = {
            AnimatedContent(
                targetState = index,
                transitionSpec = slideTransition(isReduceMotion),
                label = "StartSlideText",
            ) { SlideText(slide = StartSlide.entries[it], colors = colors) }
            // Measured and never placed
            StartSlide.entries.forEach { SlideText(slide = it, colors = colors) }
        },
    ) { measurables, constraints ->
        val shown = measurables.first().measure(constraints)
        val highest = measurables.drop(1).maxOf { it.measure(constraints).height }
        layout(constraints.maxWidth, highest) {
            shown.placeRelative(0, 0)
        }
    }
}

@Composable
private fun SlideText(
    slide: StartSlide,
    colors: SpiralStartColors,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(slide.title),
            style = ElementTheme.typography.fontHeadingLgBold,
            color = colors.text,
        )
        Text(
            text = stringResource(slide.subtitle),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = colors.secondaryText,
        )
    }
}

@Composable
private fun StartSlideSpark(
    spark: Spark,
    isHeld: Boolean,
    isReduceMotion: Boolean,
) {
    val scale by animateFloatAsState(
        targetValue = if (isHeld) 0.97f else 1f,
        // iOS's `spring(duration: 0.3, bounce: 0.2)`
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 439f),
        label = "StartSlideSpark",
    )
    val maximumSize = if (LocalDensity.current.fontScale > LARGE_FONT_SCALE) maximumSparkSizeAtLargeFont else maximumSparkSize
    AnimatedContent(
        targetState = spark,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        transitionSpec = slideTransition(isReduceMotion),
        contentAlignment = Alignment.Center,
        label = "StartSlideSpark",
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            SparkImage(
                spark = it,
                modifier = Modifier
                    .sizeIn(maxWidth = maximumSize, maxHeight = maximumSize)
                    .fillMaxSize(),
            )
        }
    }
}

/** In from the trailing side and out to the leading one, or a fade when animations are removed. */
@Composable
private fun <T> slideTransition(isReduceMotion: Boolean): AnimatedContentTransitionScope<T>.() -> ContentTransform {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val offset = with(LocalDensity.current) { slideOffset.roundToPx() } * direction
    return {
        if (isReduceMotion) {
            fadeIn(tween(FADE_MILLIS)) togetherWith fadeOut(tween(FADE_MILLIS))
        } else {
            fadeIn(slideSpring) + slideInHorizontally(slideOffsetSpring) { offset } togetherWith
                fadeOut(slideSpring) + slideOutHorizontally(slideOffsetSpring) { -offset }
        }.using(null)
    }
}

private const val FADE_MILLIS = 200

/**
 * Reads the touches and takes none of them, so that a drag that starts here scrolls the page; the page then takes it, and it is none of
 * ours any more.
 */
private suspend fun PointerInputScope.detectStoryGestures(
    isRtl: Boolean,
    onTouch: (Boolean) -> Unit,
    onHold: (Boolean) -> Unit,
    onStep: (Int) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    onTouch(true)
    try {
        val up = awaitUp(down.id, onHold)
        up?.let {
            val moved = it.position - down.position
            StartStoryGesture.step(
                duration = (it.uptimeMillis - down.uptimeMillis).milliseconds,
                movedX = moved.x.toDp(),
                movedY = moved.y.toDp(),
                x = it.position.x.toDp(),
                width = size.width.toDp(),
                isRtl = isRtl,
            )
        }?.let(onStep)
    } finally {
        onTouch(false)
        onHold(false)
    }
}

/** @return where the finger left, or null when the page took the touch. */
private suspend fun AwaitPointerEventScope.awaitUp(
    id: PointerId,
    onHold: (Boolean) -> Unit,
): PointerInputChange? {
    var isHeld = false
    while (true) {
        // Last in the event, when the page has had it
        val event = if (isHeld) {
            awaitPointerEvent(PointerEventPass.Final)
        } else {
            withTimeoutOrNull(StartStoryGesture.holdDelay.inWholeMilliseconds) { awaitPointerEvent(PointerEventPass.Final) }
        }
        val change = event?.changes?.firstOrNull { it.id == id }
        when {
            event == null -> {
                isHeld = true
                onHold(true)
            }
            change == null || change.isConsumed -> return null
            change.changedToUpIgnoreConsumed() -> return change
        }
    }
}
