/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** What makes a drawing's frames come and stop, on the test's own clock: 16 ms a frame. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceDrawingTest : RobolectricTest() {
    @Test
    fun `in silence nothing is drawn, only the level is looked at ten times a second`() = drawing {
        play(seconds = 10)

        assertThat(pictures).containsExactly(VoicePicture.REST)
        assertThat(voices.reads).isIn(Range.closed(95, 101))
    }

    @Test
    fun `a voice draws at the screen's rate, and composes and lays out nothing`() = drawing {
        voices.levels = mapOf(PEER to TALK)
        play(seconds = 2)

        assertThat(pictures.size).isIn(Range.closed(110, 126))
        assertThat(pictures.last().frame.energy).isGreaterThan(0.7)
        assertThat(pictures.zipWithNext { a, b -> b.frame.energy - a.frame.energy }.max()).isLessThan(0.35)
        assertThat(compositions).isEqualTo(1)
        assertThat(layouts).isEqualTo(1)
    }

    @Test
    fun `the frames go on through a pause between words, stop once silence has settled, and come again with the voice`() = drawing {
        voices.levels = mapOf(PEER to TALK)
        play(seconds = 1)
        voices.levels = emptyMap()
        pictures.clear()
        play(seconds = 1)
        assertThat(pictures.size).isAtLeast(55)

        play(seconds = 1)
        pictures.clear()
        play(seconds = 10)
        assertThat(pictures).isEmpty()

        voices.levels = mapOf(PEER to TALK)
        play(seconds = 1)
        // Ten looks a second: heard within one. From the rest, not at iPhone's 0.92 at once
        assertThat(pictures.first().frame.energy).isLessThan(0.25)
        assertThat(pictures.zipWithNext { a, b -> b.frame.energy - a.frame.energy }.max()).isLessThan(0.35)
        assertThat(pictures.last().frame.energy).isGreaterThan(0.7)
    }

    @Test
    fun `a screen that isn't started draws nothing and looks at nothing, and goes on where it was`() = drawing {
        voices.levels = mapOf(PEER to TALK)
        play(seconds = 1)
        val before = pictures.last().frame
        screen.currentState = Lifecycle.State.CREATED
        play(seconds = 1)
        pictures.clear()
        voices.reads = 0
        play(seconds = 10)
        assertThat(pictures).isEmpty()
        assertThat(voices.reads).isEqualTo(0)

        // Paused is still seen: a window beside another, or the floating one
        screen.currentState = Lifecycle.State.STARTED
        play(seconds = 1)
        assertThat(pictures.first().frame.energy).isWithin(0.1).of(before.energy)
        assertThat(pictures.first().frame.travel).isWithin(0.1).of(before.travel)
        assertThat(pictures.size).isAtLeast(55)
    }

    @Test
    fun `another person starts from the rest, and a new look goes on with the motion`() = drawing {
        voices.levels = mapOf(PEER to TALK)
        play(seconds = 1)
        look = 2
        playFrames(2)
        assertThat(drawnLook).isEqualTo(2)
        assertThat(pictures.last().frame.energy).isGreaterThan(0.7)

        shown = OTHER
        play(seconds = 1)
        assertThat(pictures.last()).isEqualTo(VoicePicture.REST)
    }

    @Test
    fun `without a person the loudest of the call moves it`() = drawing {
        shown = null
        voices.levels = mapOf(PEER to 0.0, OTHER to TALK)
        play(seconds = 1)
        assertThat(pictures.last().frame.energy).isGreaterThan(0.7)
    }

    @Test
    fun `with animations off it is still, and follows speaking or not at half the rate`() = drawing(
        effectContext = object : MotionDurationScale {
            override val scaleFactor = 0f
        },
    ) {
        // Known before anybody speaks: a still picture isn't the resting one of a moving
        play(seconds = 1)
        assertThat(pictures.last()).isEqualTo(VoicePicture.REST.copy(look = VoiceLook(isStill = true)))
        pictures.clear()

        voices.levels = mapOf(PEER to 0.002)
        play(seconds = 1)

        assertThat(pictures.all { it.isStill }).isTrue()
        assertThat(pictures.last().frame.energy).isGreaterThan(0.99)
        assertThat(pictures.size).isIn(Range.closed(24, 33))
    }

    @Test
    fun `with the battery saver it draws half the frames, and says so to the drawing`() = drawing {
        play(seconds = 1)
        isSaving = true
        play(seconds = 2)
        // Seen at rest too: the bar's still lines are fewer then
        assertThat(pictures.last()).isEqualTo(VoicePicture.REST.copy(look = VoiceLook(isSaving = true)))

        voices.levels = mapOf(PEER to TALK)
        play(seconds = 1)
        pictures.clear()
        play(seconds = 2)

        assertThat(pictures.all { it.isSaving }).isTrue()
        assertThat(pictures.size).isIn(Range.closed(56, 66))
    }

    @Test
    fun `a drawing asked for 30 frames has them`() = drawing(framesPerSecond = 30) {
        voices.levels = mapOf(PEER to TALK)
        play(seconds = 2)
        assertThat(pictures.size).isIn(Range.closed(52, 66))
    }

    private class Voices : CallVoiceLevels {
        var levels = emptyMap<String, Double>()
        var reads = 0

        override fun levelOf(userId: String): Double {
            reads++
            return levels[userId] ?: 0.0
        }

        override val loudest: Double get() = levels.values.maxOrNull() ?: 0.0
    }

    private class Screen : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private class Scope(private val test: AndroidComposeUiTest<ComponentActivity>, val screen: LifecycleRegistry) {
        val voices = Voices()
        var isSaving = false
        val callVoices = CallVoices(voices, isPowerSaving = { isSaving }, nanoTime = { test.mainClock.currentTime * 1_000_000 })
        val pictures = mutableListOf<VoicePicture>()
        var shown by mutableStateOf<String?>(PEER)
        var look by mutableIntStateOf(1)
        var drawnLook = 0
        var compositions = 0
        var layouts = 0

        fun play(seconds: Int) = playFrames(seconds * 1_000 / FRAME_MS)

        /** Each frame goes on the screen, which draws anew only what asked for it. */
        fun playFrames(count: Int) = repeat(count) {
            test.mainClock.advanceTimeByFrame()
            test.waitForIdle()
            test.onRoot().captureToImage()
        }
    }

    private fun drawing(
        framesPerSecond: Int = 60,
        effectContext: CoroutineContext = EmptyCoroutineContext,
        block: Scope.() -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity>(effectContext = effectContext) {
        val owner = Screen()
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val scope = Scope(this, owner.lifecycle)
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val look = scope.look
                LaunchedEffect(Unit) { scope.callVoices.listenForAll() }
                SideEffect { scope.compositions++ }
                Spacer(
                    Modifier
                        .size(100.dp)
                        .layout { measurable, constraints ->
                            scope.layouts++
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        }
                        .voiceDrawing(scope.callVoices, scope.shown, VoicePace(speechSpeed = 1.6, framesPerSecond)) {
                            scope.pictures += it
                            scope.drawnLook = look
                        }
                )
            }
        }
        onRoot().captureToImage()
        scope.block()
    }

    private companion object {
        const val PEER = "@peer:spiral.test"
        const val OTHER = "@other:spiral.test"
        const val TALK = 0.05
        const val FRAME_MS = 16
    }
}
