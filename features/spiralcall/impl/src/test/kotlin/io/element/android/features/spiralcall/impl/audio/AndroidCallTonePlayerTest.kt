/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.audio

import android.media.AudioAttributes
import android.media.AudioTrack
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.toneSamples
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack

/** W7 § 5.6: the core's samples, whole, in one track used as call signalling. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AndroidCallTonePlayerTest {
    private val written = mutableListOf<Pair<AudioTrack, Int>>()
    private val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track, data, _ -> written += track to data.size }

    @After
    fun forget() = ShadowAudioTrack.removeAudioDataListener(listener)

    @Test
    fun `a tone writes its samples once into a track for call signalling, and a new one replaces it`() {
        ShadowAudioTrack.addAudioDataListener(listener)
        val player = AndroidCallTonePlayer()

        player.play(CallTone.RINGBACK)
        val (ringback, bytes) = written.single()
        assertThat(bytes).isEqualTo(toneSamples(CallTone.RINGBACK).size * Short.SIZE_BYTES)
        assertThat(ringback.audioAttributes.usage).isEqualTo(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
        assertThat(ringback.playState).isEqualTo(AudioTrack.PLAYSTATE_PLAYING)

        player.play(CallTone.ENDED)
        assertThat(ringback.state).isEqualTo(AudioTrack.STATE_UNINITIALIZED)
        assertThat(written.last().second).isEqualTo(toneSamples(CallTone.ENDED).size * Short.SIZE_BYTES)

        player.stop()
        assertThat(written.last().first.state).isEqualTo(AudioTrack.STATE_UNINITIALIZED)
    }
}
