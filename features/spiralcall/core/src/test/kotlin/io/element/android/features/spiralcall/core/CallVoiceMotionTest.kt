/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow

/** The golden numbers are iPhone's own code run (`call-voice-motion-vectors.json`, its `about`); the rest is `NativeCallVoiceMotionTests`. */
class CallVoiceMotionTest {
    private val golden = vectors("call-voice-motion-vectors.json")

    // region iPhone's numbers

    @Test
    fun `the spring is iPhone's`() {
        for (name in listOf("springDefault", "springDrawing")) {
            val vector = golden.getValue(name).jsonObject
            var spring = VoiceSpring(vector["attack"].real!!, vector["release"].real!!)
            val rows = vector.getValue("rows").pairs.associateBy { it[0].real!!.toInt() }
            for (frame in 1..48) {
                spring = spring.advanced(if (frame <= 12) 0.8 else 0.0, 1.0 / 60)
                val row = rows[frame] ?: continue
                assertThat(spring.value).isWithin(EXACT).of(row.number(1))
                assertThat(spring.velocity).isWithin(EXACT * 100).of(row.number(2))
            }
        }
    }

    @Test
    fun `the scale of loudness is iPhone's, for an ordinary voice, a quiet, a loud and a faint one`() {
        for ((name, rows) in golden.getValue("loudness").jsonObject) {
            var loudness = VoiceLoudness()
            for (row in rows.pairs) {
                val (next, perceived) = loudness.heard(amplitude(row.number(0)), 0.4)
                loudness = next
                assertWithMessage(name).that(perceived).isWithin(EXACT).of(row.number(1))
                assertWithMessage(name).that(loudness.referenceDecibels).isWithin(EXACT).of(row.number(2))
            }
        }
    }

    @Test
    fun `the flutter is iPhone's`() {
        for (row in golden.getValue("flutter").pairs) assertThat(voiceFlutter(row.number(0), row.number(1))).isWithin(EXACT).of(row.number(2))
    }

    @Test
    fun `each drawing's motion over one voice is iPhone's`() {
        for (name in listOf("motionRing", "motionEdge", "motionRibbon")) {
            val vector = golden.getValue(name).jsonObject
            val amplitudes = vector.getValue("amplitudes").jsonArray.map { it.real!! }
            val rows = vector.getValue("rows").pairs.associateBy { it[0].real!!.toInt() }
            var motion = VoiceMotion(speechSpeed = vector["speechSpeed"].real!!)
            for (index in 0 until amplitudes.size * 24) {
                motion = motion.next(index / 60.0, amplitudes[index / 24])
                val frame = motion.frame
                val row = rows[index] ?: continue
                assertWithMessage("$name $index").that(frame.energy).isWithin(EXACT).of(row.number(1))
                assertWithMessage("$name $index").that(frame.travel).isWithin(EXACT).of(row.number(2))
            }
        }
    }

    @Test
    fun `the motion that only says speaking or not is iPhone's`() {
        val rows = golden.getValue("motionSpeakingOnly").jsonObject.getValue("rows").pairs.associateBy { it[0].real!!.toInt() }
        var motion = VoiceMotion(speechSpeed = 1.6)
        for (index in 0 until 60) {
            motion = motion.next(index / 30.0, if (index < 20) 0.05 else 0.0, isSpeakingOnly = true)
            rows[index]?.let { assertThat(motion.frame.energy).isWithin(EXACT).of(it.number(1)) }
        }
    }

    @Test
    fun `the ring round a face is iPhone's on the stage, on the assistant's page and in the pill`() {
        for (row in golden.getValue("ring").rows) {
            val diameter = row["diameter"].real!!
            val scale = auraReach(diameter, row["magnitude"].real!!) / AURA_REACH
            val layer = AuraLayer(row["layer"].whole!!.toInt(), row.frame(), diameter / 2, scale)
            assertThat(layer.radius(row["angle"].real!!)).isWithin(EXACT).of(row["out"].real!!)
        }
    }

    @Test
    fun `a tile's edge and its outline are iPhone's`() {
        for (row in golden.getValue("edge").rows) {
            assertThat(auraEdgeOffset(row["layer"].whole!!.toInt(), row.frame(), row["phase"].real!!)).isWithin(EXACT).of(row["out"].real!!)
        }
        for (row in golden.getValue("perimeter").rows) {
            val corner = row["corner"].real!!
            val outline = tileOutline(row["width"].real!!, row["height"].real!!, corner - 5, inset = 5.5, count = row["count"].whole!!.toInt())
            for ((point, expected) in outline.zip(row.getValue("samples").pairs)) {
                assertThat(point.x).isWithin(EXACT).of(expected.number(0))
                assertThat(point.y).isWithin(EXACT).of(expected.number(1))
                assertThat(point.outX).isWithin(EXACT).of(expected.number(2))
                assertThat(point.outY).isWithin(EXACT).of(expected.number(3))
            }
        }
    }

    @Test
    fun `the bar's ribbon is iPhone's`() {
        for (row in golden.getValue("ribbon").rows) {
            val width = row["width"].real!!
            val line = RibbonLine(row["line"].whole!!.toInt(), row.frame())
            assertThat(line.height(row["x"].real!!, width, ribbonGapHalf(width, row["words"].real!!))).isWithin(EXACT).of(row["out"].real!!)
        }
    }

    /** The table of `call-effects-from-ios/1-core-and-stages.md` § 2.8, as it stands there. */
    @Test
    fun `the port's own table of values`() {
        val rise = listOf(0.174026, 0.416560, 0.588857, 0.690497, 0.745354, 0.773452, 0.787355, 0.794068, 0.797250, 0.798738)
        var spring = VoiceSpring()
        for (expected in rise) {
            spring = spring.advanced(0.8, 1.0 / 60)
            assertThat(spring.value).isWithin(PRINTED).of(expected)
        }
        assertThat(VoiceSpring().advanced(1.0, 1.0 / 60).value).isWithin(PRINTED).of(0.217532)
        assertThat(VoiceSpring().advanced(1.0, 0.1).value).isWithin(PRINTED).of(0.966815)
        for ((release, fallen, settled) in listOf(Triple(0.45, 0.593123, 38), Triple(0.5, 0.642260, 42))) {
            val full = VoiceSpring(release = release).advanced(1.0, 5.0)
            assertThat(full.advanced(0.0, 0.1).value).isWithin(PRINTED).of(fallen)
            assertThat(generateSequence(full) { it.advanced(0.0, 1.0 / 60) }.indexOfFirst { it.isSettledAt(0.0) }).isEqualTo(settled)
        }

        fun printed(expected: List<Double>, actual: List<Double>) {
            for ((one, other) in expected.zip(actual)) assertThat(other).isWithin(1e-4).of(one)
        }
        printed(
            listOf(0.7628, 0.9193, 0.8421, 0.9353, 0.8184, 0.7491, 0.9158, 0.8774),
            perceived(-30.0, -26.0, -28.0, -24.0, -27.0, -29.0, -25.0, -26.0),
        )
        val quiet = perceived(*DoubleArray(16) { doubleArrayOf(-36.0, -33.0, -35.0, -34.0)[it % 4] })
        printed(listOf(0.5320, 0.6770, 0.6185, 0.6799), quiet.take(4))
        printed(listOf(0.7329, 0.8624, 0.7896, 0.8379), quiet.takeLast(4))
        printed(listOf(1.0, 0.8715, 1.0, 0.8013), perceived(-12.0, -16.0, -10.0, -15.0))
        assertThat(perceived(*DoubleArray(50) { -58.0 }).last()).isWithin(1e-4).of(0.1667)
        for ((amplitude, expected) in listOf(0.02 to 0.5842, 0.05 to 0.9158, 0.06 to 0.9818, 0.1 to 1.0)) {
            assertThat(VoiceLoudness().heard(amplitude, 0.0).second).isWithin(1e-4).of(expected)
        }

        for ((seed, expected) in listOf(0.0 to -0.756911, 1.0 to -0.269451, 2.1 to 0.111417)) {
            assertThat(voiceFlutter(1.3, seed)).isWithin(PRINTED).of(expected)
        }

        var motion = VoiceMotion(speechSpeed = 2.0, spring = VoiceSpring()).next(100.0, 0.0)
        val energies = mapOf(1 to 0.212658, 2 to 0.508178, 3 to 0.716732, 6 to 0.933456, 12 to 0.956528, 30 to 0.933085)
        for (frame in 1..30) {
            motion = motion.next(100 + frame / 60.0, 0.06)
            energies[frame]?.let { assertThat(motion.frame.energy).isWithin(PRINTED).of(it) }
            if (frame == 1) assertThat(motion.frame.travel).isWithin(PRINTED).of(0.007089)
        }
        assertThat(motion.frame.travel).isWithin(PRINTED).of(0.894490)
        val untilRest = generateSequence(1) { it + 1 }.first { frame ->
            motion = motion.next(100.5 + frame / 60.0, 0.0)
            motion.isAtRest
        }
        assertThat(untilRest).isIn(Range.closed(60, 63))
    }

    // endregion

    // region What it must feel like

    @Test
    fun `a step is followed smoothly, without going past it, and no frame jumps to it`() {
        var spring = VoiceSpring()
        var before = 0.0
        repeat(60) { frame ->
            spring = spring.advanced(0.8, 1.0 / 60)
            assertThat(spring.value).isAtLeast(before)
            assertThat(spring.value).isAtMost(0.8)
            if (frame == 0) assertThat(spring.value).isIn(Range.open(0.0, 0.25))
            before = spring.value
        }
        assertThat(spring.value).isGreaterThan(0.79)
    }

    @Test
    fun `a rise is quicker than a fall`() {
        val rising = VoiceSpring().advanced(1.0, 0.1)
        val falling = VoiceSpring().advanced(1.0, 5.0).advanced(0.0, 0.1)
        assertThat(rising.value).isGreaterThan(1 - falling.value)
    }

    @Test
    fun `the frame rate changes nothing`() {
        val rates = listOf(30, 60, 90, 120).associateWith { rate ->
            (1..rate / 5).fold(VoiceSpring()) { spring, _ -> spring.advanced(0.6, 1.0 / rate) }
        }
        for (spring in rates.values) assertThat(spring.value).isWithin(EXACT).of(rates.getValue(60).value)
    }

    @Test
    fun `no time and no number change nothing, or are silence`() {
        val spring = VoiceSpring().advanced(0.5, 0.2)
        for (seconds in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) assertThat(spring.advanced(0.9, seconds)).isEqualTo(spring)
        assertThat(spring.advanced(Double.NaN, 10.0).value).isWithin(EXACT).of(0.0)

        val loudness = VoiceLoudness()
        for (amplitude in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, 0.0005)) assertThat(loudness.heard(amplitude, 0.4)).isEqualTo(loudness to 0.0)
    }

    @Test
    fun `ordinary talk moves clearly, a quiet talker soon as well, a shout doesn't stay at the top, faint noise stays calm`() {
        val ordinary = perceived(-30.0, -26.0, -28.0, -24.0, -27.0, -29.0, -25.0, -26.0)
        assertThat(ordinary.min()).isGreaterThan(0.45)
        assertThat(ordinary.max()).isGreaterThan(0.75)

        val quiet = perceived(*DoubleArray(16) { doubleArrayOf(-36.0, -33.0, -35.0, -34.0)[it % 4] })
        assertThat(quiet.takeLast(4).max()).isGreaterThan(0.75)

        val shout = perceived(*DoubleArray(12) { doubleArrayOf(-12.0, -16.0, -10.0, -15.0)[it % 4] })
        assertThat(shout.first()).isGreaterThan(0.95)
        assertThat(shout.takeLast(8).max() - shout.takeLast(8).min()).isGreaterThan(0.12)

        assertThat(perceived(*DoubleArray(50) { -58.0 }).max()).isLessThan(0.25)
    }

    @Test
    fun `silence keeps the speaker's scale`() {
        val spoken = (1..13).fold(VoiceLoudness()) { loudness, _ -> loudness.heard(amplitude(-34.0), 0.4).first }
        val after = (1..50).fold(spoken) { loudness, _ -> loudness.heard(0.0, 0.4).first }
        assertThat(after).isEqualTo(spoken)
    }

    @Test
    fun `a pause between words keeps the motion going, and settled silence ends it`() {
        assertThat(VoiceMotion(speechSpeed = 1.6).isAtRest).isTrue()
        val pausing = VoiceMotion(speechSpeed = 1.6).woken().play(from = 0, frames = 30, amplitude = 0.06).play(from = 30, frames = 36, amplitude = 0.0)
        assertThat(pausing.isAtRest).isFalse()

        val resting = pausing.play(from = 66, frames = 90, amplitude = 0.0)
        assertThat(resting.isAtRest).isTrue()
        assertThat(resting.frame.energy).isLessThan(0.002)
        assertThat(resting.next(3.0, 0.0).frame.travel).isWithin(0.001).of(resting.frame.travel)
    }

    /** iPhone leaps here: at rest it draws nothing, and counts all of that time as one long frame. */
    @Test
    fun `a voice after a long silence rises from the rest like any other`() {
        var motion = VoiceMotion(speechSpeed = 1.6).woken().play(from = 0, frames = 30, amplitude = 0.06).play(from = 30, frames = 180, amplitude = 0.0)
        assertThat(motion.isAtRest).isTrue()

        motion = motion.woken()
        val energies = List(12) {
            motion = motion.next(60 + it / 60.0, 0.06)
            motion.frame.energy
        }

        assertThat(energies.first()).isLessThan(0.01)
        // A spring this quick is at most a third of the way further from one frame to the next
        assertThat(energies.zipWithNext { a, b -> b - a }.max()).isLessThan(0.35)
        assertThat(energies.last()).isGreaterThan(0.7)
    }

    @Test
    fun `speaking or not, whatever the loudness`() {
        fun energyOf(amplitude: Double) =
            (0 until 20).fold(VoiceMotion(speechSpeed = 1.6)) { motion, frame -> motion.next(frame / 30.0, amplitude, isSpeakingOnly = true) }.frame.energy
        assertThat(energyOf(0.02)).isEqualTo(energyOf(0.3))
        assertThat(energyOf(0.02)).isGreaterThan(0.9)
    }

    @Test
    fun `a hitch doesn't leap the pattern`() {
        val motion = VoiceMotion(speechSpeed = 2.0).play(from = 0, frames = 60, amplitude = 0.2)
        assertThat(motion.next(11.0, 0.2).frame.travel - motion.frame.travel).isAtMost(2.0 / 15 + EXACT)
    }

    @Test
    fun `a tile's edge comes out of nothing and goes back into it, and is iPhone's while somebody talks`() {
        val strengths = (0..100).map { auraEdgeStrength(it / 100.0) }
        assertThat(strengths.first()).isEqualTo(0.0)
        // iPhone's first is 0.41
        assertThat(strengths.zipWithNext { a, b -> b - a }.max()).isLessThan(0.05)
        assertThat(strengths.zipWithNext { a, b -> b - a }.min()).isAtLeast(0.0)
        for (percent in 20..100) assertThat(strengths[percent]).isWithin(EXACT).of(0.4 + 0.55 * percent / 100)
    }

    @Test
    fun `at its loudest a drawing stays within the room that is kept for it`() {
        for (time in 0 until 200) {
            val frame = VoiceFrame(energy = 1.0, time = time * 0.037, travel = time * 0.21)
            for (step in 0 until 60) {
                val angle = step / 60.0 * 2 * PI
                // Half the wider stroke of the layer
                for (layer in 0..1) {
                    assertThat(AuraLayer(layer, frame, 60.0, 1.0).radius(angle) + 2).isAtMost(60 + AURA_REACH)
                    assertThat(auraEdgeOffset(layer, frame, angle) - TILE_EDGE_INSET + 2).isAtMost(TILE_EDGE_REACH)
                }
            }
        }
    }

    // endregion

    private fun VoiceMotion.play(from: Int, frames: Int, amplitude: Double): VoiceMotion =
        (from until from + frames).fold(this) { motion, frame -> motion.next(frame / 60.0, amplitude) }

    /** Where on the speaker's scale each report is, one every 400 ms. */
    private fun perceived(vararg decibels: Double): List<Double> {
        var loudness = VoiceLoudness()
        return decibels.map {
            val (next, perceived) = loudness.heard(amplitude(it), 0.4)
            loudness = next
            perceived
        }
    }

    private fun amplitude(decibels: Double) = 10.0.pow(decibels / 20)

    private fun JsonArray.number(index: Int): Double = checkNotNull(this[index].real)

    private fun Map<String, JsonElement>.frame() = VoiceFrame(energy = this["energy"].real!!, time = this["time"]?.real ?: 0.0, travel = this["travel"].real!!)

    private companion object {
        /** As near as two languages' sines come. */
        const val EXACT = 1e-7

        /** The table prints six places. */
        const val PRINTED = 1e-6
    }
}
