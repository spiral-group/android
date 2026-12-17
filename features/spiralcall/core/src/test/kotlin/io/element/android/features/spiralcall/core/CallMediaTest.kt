/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.abs

/** W7 § 14's `groupFocus`, `videoQuality`, `startsOnSpeaker` and `deviceGone`; the 1:1 stage, the register and the tones. */
class CallMediaTest {
    private val w7 = vectors("call-vectors.json")

    @Test
    fun `the group's stage turns only on a sustained turn`() {
        val runs = w7.getValue("groupFocus").rows
        assertWithMessage("runs").that(runs).hasSize(1)
        for (run in runs) {
            var focus = GroupFocus()
            val steps = run.getValue("steps").rows
            assertWithMessage("steps").that(steps).hasSize(12)
            for (step in steps) {
                val t = step["t"].real!!
                focus = focus.update(t, step["c"].texts, step["s"].texts.toSet())
                assertWithMessage("focus at $t").that(focus.focused).isEqualTo(step["focus"].text)
                assertWithMessage("next at $t").that(focus.nextDecision(after = t)).isEqualTo(step["next"].real)
            }
        }
    }

    @Test
    fun `a breath doesn't end the staged person's turn`() {
        // W7's run doesn't decide this: a planted error that dropped the quiet hold passed it.
        var focus = GroupFocus().update(0.0, listOf("a", "b"), setOf("a", "b"))
        assertThat(focus.focused).isEqualTo("a")
        focus = focus.update(2.0, listOf("a", "b"), setOf("a", "b"))
        focus = focus.update(3.0, listOf("a", "b"), setOf("b"))
        assertWithMessage("quiet for 0 s").that(focus.focused).isEqualTo("a")
        assertThat(focus.nextDecision(after = 3.0)).isEqualTo(3.5)
        focus = focus.update(3.4, listOf("a", "b"), setOf("b"))
        assertWithMessage("quiet for 0.4 s").that(focus.focused).isEqualTo("a")
        focus = focus.update(3.5, listOf("a", "b"), setOf("b"))
        assertWithMessage("quiet for 0.5 s").that(focus.focused).isEqualTo("b")
    }

    @Test
    fun `a voice that never stops loses the stage and can't take it back in the same run`() {
        val both = listOf("a", "b")
        var focus = GroupFocus().update(0.0, both, setOf("a"))
        focus = focus.update(7.0, both, setOf("a", "b"))
        focus = focus.update(8.4, both, setOf("a", "b"))
        assertWithMessage("b spoke 1.4 s").that(focus.focused).isEqualTo("a")
        assertThat(focus.nextDecision(after = 8.4)).isEqualTo(8.5)
        focus = focus.update(8.5, both, setOf("a", "b"))
        assertWithMessage("a held it 8.5 s, b spoke 1.5 s").that(focus.focused).isEqualTo("b")
        focus = focus.update(9.0, both, setOf("a"))
        focus = focus.update(10.0, both, setOf("a"))
        assertWithMessage("a's unbroken run can't take it back").that(focus.focused).isEqualTo("b")
        focus = focus.update(11.0, both, emptySet())
        focus = focus.update(12.0, both, setOf("a"))
        focus = focus.update(13.0, both, setOf("a"))
        assertWithMessage("a new run of a's can").that(focus.focused).isEqualTo("a")
    }

    @Test
    fun `video quality follows the stage, else the count`() {
        val rows = w7.getValue("videoQuality").rows
        assertWithMessage("rows").that(rows).hasSize(7)
        for (row in rows) {
            val quality = videoQuality(
                identity = row["id"].text ?: "x",
                stagedVideoIdentities = row["staged"].texts.toSet(),
                subscribedVideoCount = row["count"].whole!!.toInt(),
            )
            assertWithMessage("$row").that(quality.name).isEqualTo(constant(row["out"].text!!))
        }
    }

    @Test
    fun `a video call and an assistant's start on the speaker, unless something external is there`() {
        val rows = w7.getValue("startsOnSpeaker").rows
        assertWithMessage("rows").that(rows).hasSize(4)
        for (row in rows) {
            val speaker = startsOnSpeaker(
                media = CallMedia.valueOf(constant(row["media"].text!!)),
                scope = CallScope.valueOf(constant(row["scope"].text!!)),
                hasExternalRoute = row["external"].flag!!,
            )
            assertWithMessage("$row").that(speaker).isEqualTo(row["out"].flag)
        }
    }

    @Test
    fun `a device going follows the system, except back to the speaker for an assistant's voice call`() {
        val rows = w7.getValue("deviceGone").rows
        assertWithMessage("rows").that(rows).hasSize(3)
        for (row in rows) {
            var register = SpeakerRegister().start("call", onSpeaker = true, isAssistantCall = row["assistantVoice"].flag!!)
            if (row["earpiecePicked"].flag!!) register = register.choose(false)
            val change = routeAfterDeviceChange(
                change = DeviceChange.GONE,
                speakerIsOutput = row["systemSpeaker"].flag!!,
                hasExternalOutput = row["otherExternalOutput"].flag!!,
                returnsToSpeaker = register.returnsToSpeaker(isVideo = false),
            )
            val expected = when (val out = row["out"].text!!) {
                "returnsToSpeaker" -> RouteChange.ReturnsToSpeaker
                else -> RouteChange.Follows(speaker = out.removePrefix("follows:").toBooleanStrict())
            }
            assertWithMessage("$row").that(change).isEqualTo(expected)
        }
    }

    @Test
    fun `a device arriving is always followed, and video never returns to the speaker`() {
        assertThat(routeAfterDeviceChange(DeviceChange.ARRIVED, speakerIsOutput = false, hasExternalOutput = true, returnsToSpeaker = true))
            .isEqualTo(RouteChange.Follows(false))
        val register = SpeakerRegister().start("call", onSpeaker = true, isAssistantCall = true)
        assertThat(register.returnsToSpeaker(isVideo = true)).isFalse()
        assertThat(register.choose(false).choose(true).returnsToSpeaker(isVideo = false)).isTrue()
    }

    @Test
    fun `each call keeps its own speaker`() {
        var register = SpeakerRegister().start("a", onSpeaker = false).choose(true)
        register = register.start("b", onSpeaker = false)
        assertThat(register.isSpeakerEnabled).isFalse()
        register = register.resume("a")
        assertThat(register.isSpeakerEnabled).isTrue()
        // A default gives way to an external route at activation; the person's pick doesn't.
        assertThat(register.settle(hasExternalRoute = true).second).isFalse()
        val (settled, changed) = SpeakerRegister().start("c", onSpeaker = true).settle(hasExternalRoute = true)
        assertThat(changed).isTrue()
        assertThat(settled.isSpeakerEnabled).isFalse()
        // Only a change of output is the device's.
        assertThat(register.follow(RouteChange.Follows(speaker = true)).second).isFalse()
        // The route before the hold comes back only over a default.
        val saved = register.state("a")
        assertThat(register.applyVideoDefault().restore(SpeakerRegister.State.OFF, "a").second).isTrue()
        assertThat(register.restore(SpeakerRegister.State.OFF, "a").second).isFalse()
        assertThat(register.release("a").current).isNull()
        assertThat(saved).isEqualTo(SpeakerRegister.State(isEnabled = true, isDefaulted = false))
    }

    @Test
    fun `the 1-1 stage shows the peer once settled or with a picture`() {
        val local = tile("@alice:s.org", isLocal = true, hasPicture = true)
        val peer = tile("@bob:s.org")
        val peerWithPicture = tile("@bob:s.org", hasPicture = true)
        assertThat(videoStage(peer, local, isPeerSettled = true, isSelfVideoLarge = false)).isEqualTo(VideoStageTiles(peer, local))
        assertThat(videoStage(peerWithPicture, local, isPeerSettled = false, isSelfVideoLarge = false)).isEqualTo(VideoStageTiles(peerWithPicture, local))
        for (remote in listOf(peer, peerWithPicture)) {
            assertThat(videoStage(remote, local, isPeerSettled = true, isSelfVideoLarge = true)).isEqualTo(VideoStageTiles(local, remote))
        }
        assertThat(videoStage(null, local, isPeerSettled = false, isSelfVideoLarge = false)).isEqualTo(VideoStageTiles(local, null))
        assertThat(videoStage(peer, local, isPeerSettled = false, isSelfVideoLarge = false)).isEqualTo(VideoStageTiles(local, peer))
        assertThat(videoStage(peer, null, isPeerSettled = false, isSelfVideoLarge = true)).isEqualTo(VideoStageTiles(peer, null))
    }

    @Test
    fun `a camera is off only when the peer is connected with no camera`() {
        assertThat(isCameraOff(tile("@bob:s.org"))).isTrue()
        assertThat(isCameraOff(tile("@bob:s.org", hasPicture = true))).isFalse()
        assertThat(isCameraOff(tile("@bob:s.org", mediaState = CallParticipant.MediaState.CONNECTING))).isFalse()
        assertThat(isCameraOff(tile("@bob:s.org", mediaState = CallParticipant.MediaState.WAITING_FOR_KEYS))).isFalse()
        assertThat(isCameraOff(tile("@bob:s.org", isCameraEnabled = true))).isFalse()
    }

    @Test
    fun `tones have the lengths of their cadences`() {
        val lengths = mapOf(
            CallTone.RINGBACK to 5000,
            CallTone.BUSY to 1000,
            CallTone.CONNECTED to 250,
            CallTone.ENDED to 580,
            CallTone.RECONNECTING to 3000,
            CallTone.WAITING to 5000,
        )
        assertThat(lengths.keys).containsExactlyElementsIn(CallTone.entries)
        for ((tone, ms) in lengths) assertWithMessage("$tone").that(toneSamples(tone).size).isEqualTo(ms * TONE_SAMPLE_RATE / 1000)
        assertThat(CallTone.entries.filter { it.loops }).containsExactly(CallTone.RINGBACK, CallTone.BUSY, CallTone.RECONNECTING, CallTone.WAITING)
        assertThat(CallTone.entries.filter { it.volume != TONE_VOLUME }).containsExactly(CallTone.WAITING)
        assertThat(TONE_VOLUME).isEqualTo(0.4f)
        assertThat(WAITING_TONE_VOLUME).isEqualTo(0.2f)
    }

    @Test
    fun `tones fade in and out over 10 ms and stay at half scale`() {
        val fade = TONE_FADE_MS * TONE_SAMPLE_RATE / 1000
        assertThat(fade).isEqualTo(80)
        val samples = toneSamples(CallTone.RINGBACK)
        val tone = 8000
        val peak = samples.take(tone).maxOf { abs(it.toInt()) }
        assertThat(peak).isAtMost(Short.MAX_VALUE / 2)
        assertThat(peak).isAtLeast(Short.MAX_VALUE / 2 - 1)
        // The edges stay under their envelope: zero at the start, rising through the fade, falling to its end.
        assertThat(samples[0]).isEqualTo(0.toShort())
        for (i in 0 until fade) {
            val bound = 0.5 * Short.MAX_VALUE * i / fade + 1
            assertWithMessage("fade-in $i").that(abs(samples[i].toInt()).toDouble()).isAtMost(bound)
            assertWithMessage("fade-out $i").that(abs(samples[tone - 1 - i].toInt()).toDouble()).isAtMost(0.5 * Short.MAX_VALUE * (i + 1) / fade + 1)
        }
        // A full-scale sample of the steady part: 425 Hz at 8 kHz peaks near the quarter period.
        assertThat(samples.slice(fade until tone - fade).maxOf { abs(it.toInt()) }).isAtLeast(Short.MAX_VALUE / 2 - 1)
        // And the off part is silence.
        assertThat(samples.drop(tone).all { it == 0.toShort() }).isTrue()
    }

    @Test
    fun `connected plays only from ringing or reconnecting`() {
        assertThat(toneOnStateChange(CallState.RINGING, CallState.CONNECTED)).isEqualTo(CallTone.CONNECTED)
        assertThat(toneOnStateChange(CallState.RECONNECTING, CallState.CONNECTED)).isEqualTo(CallTone.CONNECTED)
        assertThat(toneOnStateChange(CallState.CONNECTING, CallState.CONNECTED)).isNull()
        assertThat(toneOnStateChange(CallState.ON_HOLD, CallState.CONNECTED)).isNull()
        assertThat(toneOnStateChange(CallState.CONNECTING, CallState.RINGING)).isEqualTo(CallTone.RINGBACK)
        assertThat(toneOnStateChange(CallState.CONNECTED, CallState.RECONNECTING)).isEqualTo(CallTone.RECONNECTING)
        for (silent in listOf(CallState.ON_HOLD, CallState.CONNECTING, CallState.ENDED)) {
            assertWithMessage("$silent").that(toneOnStateChange(CallState.CONNECTED, silent)).isNull()
        }
    }

    @Test
    fun `a call ends with its tone, a failure silently`() {
        assertThat(CallEnd.Declined.endTone).isEqualTo(CallTone.BUSY)
        assertThat(CallEnd.Unanswered.endTone).isEqualTo(CallTone.BUSY)
        for (end in listOf(CallEnd.UserHungUp, CallEnd.RemoteEnded, CallEnd.ConnectionLost, CallEnd.EveryoneLeft)) {
            assertWithMessage("$end").that(end.endTone).isEqualTo(CallTone.ENDED)
        }
        assertThat(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT).endTone).isNull()
        assertThat(CallTone.BUSY.endWaitMs).isEqualTo(1_800L)
        assertThat(CallTone.ENDED.endWaitMs).isEqualTo(650L)
    }

    @Test
    fun `the screen's state is the phase, or held, or ended`() {
        val held = runLifecycle(Lifecycle(CallScope.DIRECT), listOf(callEvent("transportUp"), callEvent("mediaReady"), callEvent("hold:phoneCall"))).first
        assertThat(held.state).isEqualTo(CallState.ON_HOLD)
        val stopping = held.reduce(CallEvent.HangUp()).first
        assertThat(stopping.state).isEqualTo(CallState.ON_HOLD)
        assertThat(stopping.reduce(CallEvent.TornDown).first.state).isEqualTo(CallState.ENDED)
        assertThat(Lifecycle(CallScope.DIRECT).reduce(CallEvent.Rang).first.state).isEqualTo(CallState.RINGING)
    }

    private fun tile(
        userId: String,
        isLocal: Boolean = false,
        hasPicture: Boolean = false,
        mediaState: CallParticipant.MediaState = CallParticipant.MediaState.CONNECTED,
        isCameraEnabled: Boolean = false,
    ): VideoTile {
        val participant = CallParticipant(
            id = "$userId:D",
            userId = userId,
            isAgent = false,
            mediaState = mediaState,
            isSpeaking = false,
            isAudioEnabled = true,
            isLocal = isLocal,
            isVideoEnabled = hasPicture || isCameraEnabled,
        )
        return VideoTile(participant, if (hasPicture) VideoSource(participant.id, "T", isLocal) else null)
    }
}
