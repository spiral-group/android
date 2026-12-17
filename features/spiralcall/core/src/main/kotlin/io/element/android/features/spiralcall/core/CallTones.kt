/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** One stretch of a tone: [frequencyHz] null is silence. */
data class ToneSegment(val frequencyHz: Double?, val durationMs: Int)

/** The in-call signalling tones (W7 § 5.6, iOS `NativeCallTone`), synthesised so no audio assets ship. */
enum class CallTone(val segments: List<ToneSegment>, val loops: Boolean, val volume: Float = TONE_VOLUME) {
    /** 425 Hz, 1 s on, 4 s off: the outgoing call rings. */
    RINGBACK(listOf(ToneSegment(425.0, 1000), ToneSegment(null, 4000)), loops = true),

    /** 425 Hz, 0.5 s on, 0.5 s off: declined or not answered. */
    BUSY(listOf(ToneSegment(425.0, 500), ToneSegment(null, 500)), loops = true),

    /** A short two-note blip: the call connected. */
    CONNECTED(listOf(ToneSegment(500.0, 90), ToneSegment(null, 40), ToneSegment(700.0, 120)), loops = false),

    /** A short double beep: the call ended. */
    ENDED(listOf(ToneSegment(425.0, 220), ToneSegment(null, 140), ToneSegment(425.0, 220)), loops = false),

    /** A quiet tick: the transport is reconnecting. */
    RECONNECTING(listOf(ToneSegment(425.0, 150), ToneSegment(null, 2850)), loops = true),

    /**
     * Android's own (W7 § 8.4; on iPhone the system plays it): a second call rings while this one is live. 425 Hz 200 ms
     * twice every 5 s, quieter. The pause between the two beeps isn't in the spec; 200 ms is ours.
     */
    WAITING(
        listOf(ToneSegment(425.0, 200), ToneSegment(null, 200), ToneSegment(425.0, 200), ToneSegment(null, 4400)),
        loops = true,
        volume = WAITING_TONE_VOLUME,
    ),
}

/** The player's volume for the tones (iOS `AVAudioPlayer.volume`). */
const val TONE_VOLUME = 0.4f

const val WAITING_TONE_VOLUME = 0.2f

const val TONE_SAMPLE_RATE = 8_000

/** Each tone's edges fade over this long, so they don't click. */
const val TONE_FADE_MS = 10

/** 16-bit mono PCM at [TONE_SAMPLE_RATE], at half of full scale, with [TONE_FADE_MS] fades at each tone's edges. */
fun toneSamples(tone: CallTone): ShortArray {
    val amplitude = 0.5 * Short.MAX_VALUE
    val fade = TONE_FADE_MS * TONE_SAMPLE_RATE / 1000
    val samples = ShortArray(tone.segments.sumOf { it.durationMs * TONE_SAMPLE_RATE / 1000 })
    var offset = 0
    for (segment in tone.segments) {
        val count = segment.durationMs * TONE_SAMPLE_RATE / 1000
        val frequency = segment.frequencyHz
        if (frequency != null) {
            for (i in 0 until count) {
                val envelope = min(1.0, min(i.toDouble(), (count - i).toDouble()) / fade)
                samples[offset + i] = (amplitude * envelope * sin(2 * PI * frequency * i / TONE_SAMPLE_RATE)).toInt().toShort()
            }
        }
        offset += count
    }
    return samples
}

/** What a call's screen says it is (W7 § 2). Stopping keeps the state under it until the teardown is done. */
enum class CallState { CONNECTING, RINGING, CONNECTED, ON_HOLD, RECONNECTING, ENDED }

val Lifecycle.state: CallState
    get() = when {
        ended != null -> CallState.ENDED
        isHeld -> CallState.ON_HOLD
        else -> when (phase) {
            CallPhase.CONNECTING -> CallState.CONNECTING
            CallPhase.RINGING -> CallState.RINGING
            CallPhase.CONNECTED -> CallState.CONNECTED
            CallPhase.RECONNECTING -> CallState.RECONNECTING
        }
    }

/**
 * The tone when the call's state changed from [old] to [new]; null is silence. `connected` plays only from ringing or
 * reconnecting (iOS `NativeCallSession.updateTones`).
 */
fun toneOnStateChange(old: CallState, new: CallState): CallTone? = when (new) {
    CallState.RINGING -> CallTone.RINGBACK
    CallState.CONNECTED -> if (old == CallState.RINGING || old == CallState.RECONNECTING) CallTone.CONNECTED else null
    CallState.RECONNECTING -> CallTone.RECONNECTING
    CallState.ON_HOLD, CallState.CONNECTING, CallState.ENDED -> null
}

/** The tone a call ends with; a failure ends silently, with its alert. */
val CallEnd.endTone: CallTone?
    get() = when (this) {
        CallEnd.UserHungUp, CallEnd.RemoteEnded, CallEnd.ConnectionLost, CallEnd.EveryoneLeft -> CallTone.ENDED
        CallEnd.Declined, CallEnd.Unanswered -> CallTone.BUSY
        is CallEnd.Failed -> null
    }

/** How long the stop lets the end tone play before it leaves: the busy cadence needs a couple of cycles to be recognised. */
val CallTone.endWaitMs: Long
    get() = if (this == CallTone.BUSY) 1_800L else 650L
