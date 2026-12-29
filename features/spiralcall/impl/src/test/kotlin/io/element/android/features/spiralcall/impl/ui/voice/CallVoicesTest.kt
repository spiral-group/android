/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.spiralcall.impl.ui.voice

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallVoiceLevels
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The one ear of a call for its drawings at rest. */
class CallVoicesTest {
    @Test
    fun `many drawings at rest are one loop, and none once nobody rests`() = runTest {
        val call = Call(this)
        val faces = List(12) { index -> async { call.voices.awaitVoice("@$index:spiral.test", VoiceLook()) } }
        advanceTimeBy(1_050)
        // One look of the phone's a turn, however many faces
        assertThat(call.turns).isEqualTo(10)

        faces.forEach { it.cancel() }
        runCurrent()
        call.turns = 0
        advanceTimeBy(5_000)
        assertThat(call.turns).isEqualTo(0)
    }

    @Test
    fun `a voice wakes its own drawing and the bar's, and nobody else's`() = runTest {
        val call = Call(this)
        val mira = async { call.voices.awaitVoice(MIRA, VoiceLook()) }
        val alex = async { call.voices.awaitVoice(ALEX, VoiceLook()) }
        val bar = async { call.voices.awaitVoice(null, VoiceLook()) }
        advanceTimeBy(1_000)
        // Under this nothing is speech
        call.levels = mapOf(MIRA to 0.001)
        advanceTimeBy(1_000)
        assertThat(mira.isCompleted || bar.isCompleted).isFalse()

        call.levels = mapOf(MIRA to 0.05)
        advanceTimeBy(101)

        assertThat(mira.await()).isTrue()
        assertThat(bar.await()).isTrue()
        assertThat(alex.isCompleted).isFalse()
        call.levels = mapOf(ALEX to 0.05)
        advanceTimeBy(101)
        assertThat(alex.await()).isTrue()
    }

    @Test
    fun `the battery saver is asked for once a second, and told to who rests with the old look`() = runTest {
        val call = Call(this)
        val face = async { call.voices.awaitVoice(MIRA, VoiceLook()) }
        advanceTimeBy(3_050)
        assertThat(call.asked).isIn(listOf(3, 4))

        call.isSaving = true
        advanceTimeBy(1_100)
        assertThat(face.await()).isFalse()
        assertThat(call.voices.look(coroutineContext)).isEqualTo(VoiceLook(isSaving = true))
    }

    private class Call(test: TestScope) {
        var levels = emptyMap<String, Double>()
        var isSaving = false
        var asked = 0
        var turns = 0
        val voices = CallVoices(
            levels = object : CallVoiceLevels {
                override fun levelOf(userId: String) = levels[userId] ?: 0.0
                override val loudest get() = levels.values.maxOrNull() ?: 0.0
            },
            isPowerSaving = {
                asked++
                isSaving
            },
            nanoTime = {
                turns++
                test.currentTime * 1_000_000
            },
        )

        init {
            test.backgroundScope.launch { voices.listenForAll() }
        }
    }

    private companion object {
        const val MIRA = "@mira:spiral.test"
        const val ALEX = "@alex:spiral.test"
    }
}
