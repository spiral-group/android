/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.math.hypot

/** Where the three drawings leave their ink, on white, one dp a pixel. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceDrawingsTest : RobolectricTest() {
    @Test
    fun `the Aura rests as a circle 7 dp outside the face, and round the pill's as nothing`() {
        val rest = ink(FACE, level = 0.0) { CallAura(PEER, Modifier.size(120.dp), color = Color.Black) }
        assertThat(rest).isNotEmpty()
        for (at in rest) assertThat(at.fromMiddle(FACE)).isWithin(2.5).of(67.0)
        assertThat(ink(FACE, level = 0.0) { CallAura(PEER, Modifier.size(120.dp), restingVisibility = 0f, color = Color.Black) }).isEmpty()
    }

    @Test
    fun `without a call the Aura and the Ribbon are drawn at rest, as in a call where nobody speaks`() {
        val aura: @Composable () -> Unit = { CallAura(PEER, Modifier.size(120.dp), color = Color.Black) }
        assertThat(ink(FACE, level = null, content = aura)).isEqualTo(ink(FACE, level = 0.0, content = aura))
        val ribbon: @Composable () -> Unit = { CallRibbon({ 100 }, Color.Black, Modifier.size(320.dp, 48.dp)) }
        assertThat(ink(BAR, level = null, content = ribbon)).isEqualTo(ink(BAR, level = 0.0, content = ribbon))
        assertThat(ink(BAR, level = null, content = ribbon)).isNotEmpty()
    }

    @Test
    fun `a voice bends the Aura further, never over its reach`() {
        val loud = ink(FACE, level = 0.3) { CallAura(PEER, Modifier.size(120.dp), color = Color.Black) }
        assertThat(loud.maxOf { it.fromMiddle(FACE) }).isGreaterThan(75.0)
        assertThat(loud.maxOf { it.fromMiddle(FACE) }).isLessThan(91.0)

        val page = ink(300, level = 0.3) { CallAura(PEER, Modifier.size(168.dp), magnitude = 1.6f, color = Color.Black) }
        assertThat(page.maxOf { it.fromMiddle(300) }).isGreaterThan(84 + 24.0)
        assertThat(page.maxOf { it.fromMiddle(300) }).isLessThan(84 + 49.0)
    }

    /** iPhone's ring is told a size and goes under a face that grew with the text. */
    @Test
    fun `the Aura follows the size its face really has`() {
        for ((face, middle) in listOf(150 to 82.0, 60 to 33.5)) {
            val rest = ink(FACE, level = 0.0) { CallAura(PEER, Modifier.size(face.dp), color = Color.Black) }
            for (at in rest) assertThat(at.fromMiddle(FACE)).isWithin(2.5).of(middle)
        }
    }

    @Test
    fun `with animations off the Aura is a circle whatever is said`() {
        val still = ink(FACE, level = 0.3, isStill = true) { CallAura(PEER, Modifier.size(120.dp), color = Color.Black) }
        for (at in still) assertThat(at.fromMiddle(FACE)).isWithin(2.5).of(66.0)
    }

    @Test
    fun `a tile has no edge in silence, and one round it while its person speaks`() {
        val tile: @Composable () -> Unit = { CallTileEdge(PEER, 16.dp, Modifier.size(80.dp, 100.dp), color = Color.Black) }
        assertThat(ink(140, level = 0.0, content = tile)).isEmpty()

        val loud = ink(140, level = 0.3, content = tile)
        assertThat(loud).isNotEmpty()
        // The picture itself stays clear, and the edge within 6 dp of the tile
        for ((x, y) in loud) {
            val inside = minOf(40 - abs(x - 69.5), 50 - abs(y - 69.5))
            assertThat(inside).isLessThan(14.0)
            assertThat(inside).isAtLeast(-6.5)
        }
        assertThat(ink(140, level = 0.3, isStill = true, content = tile)).isNotEmpty()
    }

    @Test
    fun `the Ribbon never runs under the words, however loud the call is, and is alike on both sides`() {
        val loud = ink(BAR, level = 0.3) { CallRibbon({ 100 }, Color.Black, Modifier.size(320.dp, 48.dp)) }

        assertThat(loud.none { (x, _) -> x in 100..219 }).isTrue()
        assertThat(loud.any { (x, _) -> x < 90 }).isTrue()
        assertThat(loud.any { (x, _) -> x > 230 }).isTrue()
        // Within the bar's height
        for ((_, y) in loud) assertThat(abs(y - BAR / 2)).isAtMost(24)
    }

    @Test
    fun `words as wide as the bar leave the Ribbon its two ends`() {
        val rest = ink(BAR, level = 0.3) { CallRibbon({ 320 }, Color.Black, Modifier.size(320.dp, 48.dp)) }
        assertThat(rest.none { (x, _) -> x in 25..294 }).isTrue()
    }

    private fun Pair<Int, Int>.fromMiddle(size: Int) = hypot(first + 0.5 - size / 2.0, second + 0.5 - size / 2.0)

    /** The pixels that aren't white after a second of a voice of [level], in a square of [size] with [content] in its middle. */
    private fun ink(size: Int, level: Double?, isStill: Boolean = false, content: @Composable () -> Unit): Set<Pair<Int, Int>> {
        val ink = mutableSetOf<Pair<Int, Int>>()
        val animations = object : MotionDurationScale {
            override val scaleFactor = 0f
        }
        runAndroidComposeUiTest<ComponentActivity>(effectContext = if (isStill) animations else EmptyCoroutineContext) {
            mainClock.autoAdvance = false
            val voices = level?.let(::Steady)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    val place = @Composable {
                        Box(Modifier.testTag("place").size(size.dp).background(Color.White), contentAlignment = Alignment.Center) { content() }
                    }
                    if (voices == null) place() else ProvideCallVoices(voices, place)
                }
            }
            repeat(60) { mainClock.advanceTimeByFrame() }
            waitForIdle()
            val pixels = onNodeWithTag("place").captureToImage().toPixelMap()
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) if (pixels[x, y].red < 0.97f) ink += x to y
        }
        return ink
    }

    private class Steady(private val level: Double) : CallVoiceLevels {
        override fun levelOf(userId: String) = level
        override val loudest = level
    }

    private companion object {
        const val PEER = "@peer:spiral.test"
        const val FACE = 200
        const val BAR = 320
    }
}
