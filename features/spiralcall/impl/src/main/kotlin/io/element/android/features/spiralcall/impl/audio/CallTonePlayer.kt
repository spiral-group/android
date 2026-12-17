/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.TONE_SAMPLE_RATE
import io.element.android.features.spiralcall.core.toneSamples
import io.element.android.libraries.core.extensions.runCatchingExceptions
import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Plays one call tone at a time (W7 § 5.6). */
interface CallTonePlayer {
    /** Replaces the tone playing, if any. A looping tone plays until [stop]. */
    fun play(tone: CallTone)

    fun stop()
}

/**
 * The tones from the core's samples in a static [AudioTrack], as call signalling: `USAGE_VOICE_COMMUNICATION_SIGNALLING`
 * follows the call's route and volume, and is no music to duck. No assets ship.
 */
@ContributesBinding(AppScope::class)
class AndroidCallTonePlayer : CallTonePlayer {
    private var track: AudioTrack? = null

    override fun play(tone: CallTone) {
        stop()
        val samples = toneSamples(tone)
        // As bytes in the platform's order: PCM 16 bit either way, and the write every Android version takes alike
        val bytes = ByteBuffer.allocate(samples.size * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
            .apply { asShortBuffer().put(samples) }
            .array()
        runCatchingExceptions {
            val track = AudioTrack.Builder()
                .setAudioAttributes(ATTRIBUTES)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(TONE_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(bytes.size)
                .build()
            this.track = track
            track.write(bytes, 0, bytes.size)
            if (tone.loops) track.setLoopPoints(0, samples.size, -1)
            track.setVolume(tone.volume)
            track.play()
        }.onFailure {
            // A missing tone is no reason to fail a call
            Timber.w("The call tone %s didn't play: %s", tone, it.javaClass.simpleName)
            stop()
        }
    }

    override fun stop() {
        val track = track ?: return
        this.track = null
        runCatchingExceptions {
            track.stop()
            track.release()
        }
    }

    companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
