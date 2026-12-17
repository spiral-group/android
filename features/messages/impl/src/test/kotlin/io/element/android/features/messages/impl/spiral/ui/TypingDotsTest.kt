/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The typing line's dots: a soft wave from the first, still with animations off, and only while the chat is on screen. */
class TypingDotsTest : RobolectricTest() {
    private fun TypingDotsState.shown() = List(3) { alpha(it) }

    @Test
    fun `the stem drops the ellipsis the dots replace, and nothing else`() {
        assertThat(typingStem("typing…")).isEqualTo("typing")
        assertThat(typingStem("пише...")).isEqualTo("пише")
        assertThat(typingStem(" is typing")).isEqualTo(" is typing")
        assertThat(typingStem("")).isEqualTo("")
    }

    @Test
    fun `each dot in turn is full at its own part of the wave and faded between`() {
        listOf(0f, 1f / 3, 2f / 3).forEachIndexed { index, phase ->
            assertThat(waveAlpha(index, phase)).isWithin(1e-4f).of(1f)
            (0 until 3).filter { it != index }.forEach { other -> assertThat(waveAlpha(other, phase)).isLessThan(0.5f) }
        }
        // A pass ends where it began, so the loop has no jump
        repeat(3) { assertThat(waveAlpha(it, 1f)).isWithin(1e-4f).of(waveAlpha(it, 0f)) }
        val all = (0..100).flatMap { step -> List(3) { waveAlpha(it, step / 100f) } }
        assertThat(all.min()).isAtLeast(0.3f)
        assertThat(all.max()).isAtMost(1f)
    }

    @Test
    fun `the wave runs over the dots from the first, about 1·2 s a pass`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        lateinit var state: TypingDotsState
        setContent {
            ElementTheme {
                state = rememberTypingDotsState()
                TypingDots(ElementTheme.typography.fontBodySmRegular, ElementTheme.colors.textActionAccent, state = state)
            }
        }
        fun brightest() = state.shown().let { it.indexOf(it.max()) }
        mainClock.advanceTimeBy(50)
        assertThat(brightest()).isEqualTo(0)
        mainClock.advanceTimeBy(400)
        assertThat(brightest()).isEqualTo(1)
        mainClock.advanceTimeBy(400)
        assertThat(brightest()).isEqualTo(2)
        mainClock.advanceTimeBy(400)
        assertThat(brightest()).isEqualTo(0)
    }

    @Test
    fun `with the system's animations off the three dots stand still`() = runAndroidComposeUiTest<ComponentActivity> {
        val resolver = activity!!.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            mainClock.autoAdvance = false
            lateinit var state: TypingDotsState
            setContent {
                ElementTheme {
                    state = rememberTypingDotsState()
                    TypingDots(ElementTheme.typography.fontBodySmRegular, ElementTheme.colors.textActionAccent, state = state)
                }
            }
            val seen = mutableSetOf<List<Float>>()
            repeat(20) {
                mainClock.advanceTimeBy(100)
                seen += state.shown()
            }
            assertThat(seen).containsExactly(listOf(1f, 1f, 1f))
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    @Test
    fun `the dots stop while the chat is in the background, and go on when it is back`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        val lifecycle = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        lateinit var state: TypingDotsState
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                ElementTheme {
                    state = rememberTypingDotsState()
                    TypingDots(ElementTheme.typography.fontBodySmRegular, ElementTheme.colors.textActionAccent, state = state)
                }
            }
        }
        mainClock.advanceTimeBy(500)
        runOnIdle { lifecycle.givenState(Lifecycle.State.CREATED) }
        val stopped = state.shown()
        val seen = mutableSetOf<List<Float>>()
        repeat(20) {
            mainClock.advanceTimeBy(100)
            seen += state.shown()
        }
        assertThat(seen).containsExactly(stopped)
        runOnIdle { lifecycle.givenState(Lifecycle.State.RESUMED) }
        // The wave goes on from where it stopped, it doesn't start over
        mainClock.advanceTimeBy(32)
        state.shown().zip(stopped).forEach { (now, then) -> assertThat(now).isWithin(0.1f).of(then) }
        repeat(20) {
            mainClock.advanceTimeBy(100)
            seen += state.shown()
        }
        assertThat(seen.size).isGreaterThan(1)
    }

    @Test
    fun `turning the system's animations off with the chat on screen stills the dots at once, and on moves them again`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val resolver = activity!!.contentResolver
            val scale = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
            try {
                mainClock.autoAdvance = false
                lateinit var state: TypingDotsState
                setContent {
                    ElementTheme {
                        state = rememberTypingDotsState()
                        TypingDots(ElementTheme.typography.fontBodySmRegular, ElementTheme.colors.textActionAccent, state = state)
                    }
                }
                mainClock.advanceTimeBy(300)
                assertThat(state.shown().toSet().size).isGreaterThan(1)
                Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
                resolver.notifyChange(scale, null)
                shadowOf(Looper.getMainLooper()).idle()
                val seen = mutableSetOf<List<Float>>()
                repeat(10) {
                    mainClock.advanceTimeBy(100)
                    seen += state.shown()
                }
                assertThat(seen).containsExactly(listOf(1f, 1f, 1f))
                Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                resolver.notifyChange(scale, null)
                shadowOf(Looper.getMainLooper()).idle()
                repeat(10) {
                    mainClock.advanceTimeBy(100)
                    seen += state.shown()
                }
                assertThat(seen.size).isGreaterThan(2)
            } finally {
                Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }
        }

    @Test
    fun `the first dot is the first read, leftmost left to right and rightmost right to left`() {
        val width = 3 * 4f + 2 * 2f
        val ltr = List(3) { dotCentreX(it, width, dot = 4f, gap = 2f, isRtl = false) }
        val rtl = List(3) { dotCentreX(it, width, dot = 4f, gap = 2f, isRtl = true) }
        assertThat(ltr).containsExactly(2f, 8f, 14f).inOrder()
        assertThat(rtl).containsExactly(14f, 8f, 2f).inOrder()
    }
}
