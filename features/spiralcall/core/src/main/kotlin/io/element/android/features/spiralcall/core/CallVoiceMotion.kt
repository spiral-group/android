/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The motion behind the call's voice-driven drawings, number for number iPhone's (`NativeCallVoiceMotion.swift`, question 383).
 *
 * The SFU tells a voice's loudness every 400 ms, as a linear amplitude between 0.02 and 0.2 while someone talks and 0 between utterances.
 * Drawn as it comes it would jump two or three times a second and barely move. So it is put on the scale people hear, adapted to the
 * speaker ([VoiceLoudness]), then followed frame by frame by a critically damped spring ([VoiceSpring]): smooth between the steps, never
 * past its target, at rest in silence.
 */

/** Follows a target, quicker up than down. Exact, not integrated: the result doesn't depend on the frame rate. */
data class VoiceSpring(
    /** Seconds a rise takes to mostly arrive, and a fall under it: a voice starts sharply and trails off. */
    val attack: Double = 0.12,
    val release: Double = 0.45,
    val value: Double = 0.0,
    val velocity: Double = 0.0,
) {
    /** [seconds] nearer to [target]. A target that is no number is silence; no time, or less, changes nothing. */
    fun advanced(target: Double, seconds: Double): VoiceSpring {
        if (!seconds.isFinite() || seconds <= 0) return this
        val goal = if (target.isFinite()) target else 0.0
        val omega = 2 * PI / max(if (goal > value) attack else release, SHORTEST)
        val offset = value - goal
        val carried = velocity + omega * offset
        val decay = exp(-omega * seconds)
        return copy(value = goal + (offset + carried * seconds) * decay, velocity = (velocity - omega * carried * seconds) * decay)
    }

    /** Another frame would draw the same picture. */
    fun isSettledAt(target: Double): Boolean = abs(value - target) < 0.002 && abs(velocity) < 0.02

    private companion object {
        const val SHORTEST = 0.001
    }
}

/**
 * The SFU's amplitude on the speaker's own scale. A fixed range of decibels moves for a shout and barely for talk (operator, question 383),
 * so the scale follows the voice: a reference that rises at once with a louder word and settles back over seconds. Ordinary talk is in the
 * upper half, a quiet talker is lifted within seconds, a shout reaches the top without staying there. Silence keeps the reference.
 */
data class VoiceLoudness(val referenceDecibels: Double = STARTING_REFERENCE) {
    /** The scale once [amplitude] was heard, [seconds] after the last one; and where on it that is, 0..1. */
    fun heard(amplitude: Double, seconds: Double): Pair<VoiceLoudness, Double> {
        if (!amplitude.isFinite() || amplitude <= 0) return this to 0.0
        val decibels = 20 * log10(amplitude)
        if (decibels <= SILENCE_DECIBELS) return this to 0.0
        val time = if (decibels > referenceDecibels) REFERENCE_ATTACK else REFERENCE_RELEASE
        val step = if (seconds > 0 && seconds.isFinite()) 1 - exp(-seconds / time) else 0.0
        // However quiet or loud the voice: faint noise is never blown up into motion
        val reference = (referenceDecibels + (decibels - referenceDecibels) * step).coerceIn(LOWEST_REFERENCE, HIGHEST_REFERENCE)
        val top = reference + HEADROOM
        return VoiceLoudness(reference) to ((decibels - (top - SPAN)) / SPAN).coerceIn(0.0, 1.0)
    }

    companion object {
        /** Under this amplitude nothing is speech (-60 dB). */
        const val SILENCE_AMPLITUDE = 0.001
        private const val SILENCE_DECIBELS = -60.0

        /** What a call starts from: a phone's ordinary talk. */
        private const val STARTING_REFERENCE = -26.0
        private const val LOWEST_REFERENCE = -40.0
        private const val HIGHEST_REFERENCE = -12.0

        /** The scale's length, and how far over the reference it ends: louder words still show. */
        private const val SPAN = 24.0
        private const val HEADROOM = 2.0
        private const val REFERENCE_ATTACK = 0.25
        private const val REFERENCE_RELEASE = 5.0
    }
}

/** A wobble in -1..1 at a syllable's rate, which the SFU's steps are too coarse to carry: three sines that never line up into a loop. */
fun voiceFlutter(time: Double, seed: Double = 0.0): Double =
    0.5 * sin(time * 2 * PI * 4.3 + seed * 1.7) +
        0.3 * sin(time * 2 * PI * 6.7 + seed * 2.9) +
        0.2 * sin(time * 2 * PI * 2.9 + seed * 0.6)

/**
 * What a drawing draws at one moment.
 *
 * @property energy the followed level, 0..1.
 * @property time in seconds, for what runs on a clock of its own.
 * @property travel how far the pattern has moved: faster as the voice gets louder, not at all in silence.
 */
data class VoiceFrame(val energy: Double, val time: Double, val travel: Double) {
    companion object {
        val REST = VoiceFrame(energy = 0.0, time = 0.0, travel = 0.0)
    }
}

/** One drawing's motion, from one frame to the [next]. At rest it needs no frames, until it is [woken]. */
data class VoiceMotion(
    /** How fast the pattern travels at full voice, a second. */
    val speechSpeed: Double,
    /** Seconds of settled silence before it is at rest: the pauses between words keep the frames coming. */
    val restDelay: Double = 1.0,
    private val spring: VoiceSpring = VoiceSpring(attack = 0.12, release = 0.5),
    private val loudness: VoiceLoudness = VoiceLoudness(),
    private val lastTime: Double? = null,
    private val silentSince: Double? = null,
    /** What to draw now. */
    val frame: VoiceFrame = VoiceFrame.REST,
    /** Silence has settled, or nothing was heard yet: another frame would draw the same. */
    val isAtRest: Boolean = true,
) {
    /** At [time], in seconds, towards the SFU's [amplitude]; with [isSpeakingOnly] towards speaking or not, whatever the loudness. */
    fun next(time: Double, amplitude: Double, isSpeakingOnly: Boolean = false): VoiceMotion {
        // A long gap (a hitch) moves the spring, never the pattern by a leap
        val elapsed = lastTime?.let { (time - it).coerceIn(0.0, LONGEST_GAP) } ?: 0.0
        val (scale, perceived) = if (isSpeakingOnly) loudness to (if (amplitude > 0) 1.0 else 0.0) else loudness.heard(amplitude, elapsed)
        val followed = spring.advanced(perceived, elapsed)
        val energy = followed.value.coerceIn(0.0, 1.0)
        val silence = if (perceived == 0.0) silentSince ?: time else null
        return copy(
            spring = followed,
            loudness = scale,
            lastTime = time,
            silentSince = silence,
            frame = VoiceFrame(energy, time, travel = frame.travel + min(elapsed, LONGEST_STEP) * speechSpeed * energy),
            isAtRest = followed.isSettledAt(0.0) && silence != null && time - silence >= restDelay,
        )
    }

    /**
     * The voice is back. The time at rest isn't a gap in the motion: the next frame starts from the rest and rises from there. iPhone counts
     * it, and leaps to the voice's level in its first frame.
     */
    fun woken(): VoiceMotion = copy(lastTime = null, silentSince = null, isAtRest = false)

    private companion object {
        const val LONGEST_GAP = 0.5
        const val LONGEST_STEP = 1.0 / 15.0
    }
}
