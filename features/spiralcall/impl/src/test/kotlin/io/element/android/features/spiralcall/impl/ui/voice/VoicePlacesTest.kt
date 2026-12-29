/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.DpRect
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.CALL_FACE
import io.element.android.features.spiralcall.impl.ui.CallBar
import io.element.android.features.spiralcall.impl.ui.CallBarState
import io.element.android.features.spiralcall.impl.ui.CallPeer
import io.element.android.features.spiralcall.impl.ui.CallScreenState
import io.element.android.features.spiralcall.impl.ui.CallScreenView
import io.element.android.features.spiralcall.impl.ui.CallStatus
import io.element.android.features.spiralcall.impl.ui.CapsuleAgent
import io.element.android.features.spiralcall.impl.ui.GroupCallState
import io.element.android.features.spiralcall.impl.ui.SeatState
import io.element.android.features.spiralcall.impl.ui.aCallScreenState
import io.element.android.features.spiralcall.impl.ui.aCapsuleState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantStageState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Whose voice each place of the call draws, at every moment of it (iPhone's table, `call-effects-from-ios/1-core-and-stages.md` § 6): a
 * drawing at rest asks for its voice ten times a second, so who is asked for in one look is who is drawn, and how many times.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoicePlacesTest : RobolectricTest() {
    private val voices = Voices()
    private var state by mutableStateOf(aCallScreenState(CallStatus.Ringing))
    private var isInPip by mutableStateOf(false)

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `a voice call draws the other one alone, from when they are here to its end, and moves nothing for it`() = call {
        assertThat(drawn()).isEmpty()
        val ringing = placed()
        for ((what, next) in listOf(
            "they answer" to aCallScreenState(PRESENT),
            "it is held" to aCallScreenState(CallStatus.OnHold),
            "the link drops" to aCallScreenState(CallStatus.Reconnecting),
            "I am muted" to aCallScreenState(PRESENT, isMuted = true),
            "it ends" to aCallScreenState(CallStatus.Ended(CallEnd.RemoteEnded, 60_000), signalBars = null),
        )) {
            show(next)
            assertWithMessage(what).that(drawn()).containsExactly(PEER)
        }
        show(aCallScreenState(PRESENT))
        val rest = placed()
        assertThat(rest).isEqualTo(ringing)
        voices.levels[PEER] = LOUD
        mainClock.advanceTimeBy(600)
        assertThat(placed()).isEqualTo(rest)
    }

    @Test
    @Config(qualifiers = "en-w640dp-h312dp-land")
    fun `on its side the smaller face has it`() = call {
        show(aCallScreenState(PRESENT))
        assertThat(drawn()).containsExactly(PEER)
    }

    @Test
    @Config(qualifiers = "en-w320dp-h284dp")
    fun `a window without the face draws nothing`() = call {
        show(aCallScreenState(PRESENT))
        assertThat(drawn()).isEmpty()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `a video call draws nothing round the picture that fills it, one's own voice in the corner, and the other's face with the camera off`() = call {
        show(aCallScreenState(PRESENT, remoteVideo = PICTURE))
        assertThat(drawn()).isEmpty()
        show(aCallScreenState(PRESENT, isCameraOn = true, remoteVideo = PICTURE, localVideo = OWN))
        assertThat(drawn()).containsExactly(ME)
        show(aCallScreenState(PRESENT, isCameraOn = true, remoteVideo = PICTURE, isRemoteVideoPaused = true, localVideo = OWN))
        assertThat(drawn()).containsExactly(ME)
        show(aCallScreenState(PRESENT, isCameraOn = true, localVideo = OWN))
        assertThat(drawn()).containsExactly(PEER, ME)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `after a swap in mid-word the corner draws who is in it, once, and the large picture nothing`() = call {
        show(aCallScreenState(PRESENT, isCameraOn = true, remoteVideo = PICTURE, localVideo = OWN))
        voices.levels[ME] = LOUD
        mainClock.advanceTimeBy(600)
        onNodeWithContentDescription("You").performClick()
        voices.levels.clear()
        assertThat(drawn()).containsExactly(PEER)
        // Their camera goes: their face there, in the same edge
        show(aCallScreenState(PRESENT, isCameraOn = true, localVideo = OWN))
        assertThat(drawn()).containsExactly(PEER)

        show(page(CallStatus.Present(people = 0, agents = 1)).copy(localVideo = OWN))
        assertThat(drawn()).containsExactly(AGENT, ME)
        onNodeWithContentDescription("You").performClick()
        assertThat(drawn()).containsExactly(AGENT)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `in picture-in-picture the face has the peer's voice alone, a picture nobody's, and coming back everybody is drawn`() = call {
        show(aCallScreenState(PRESENT, isCameraOn = true, localVideo = OWN))
        runOnUiThread { isInPip = true }
        assertThat(drawn()).containsExactly(PEER)
        show(aCallScreenState(PRESENT, remoteVideo = PICTURE))
        assertThat(drawn()).isEmpty()
        show(group(listOf("@a:h", "@b:h", ME), hasVideo = false))
        assertThat(drawn()).containsExactly("@a:h")
        // The arc stands where the voice does
        show(aCallScreenState(CallStatus.Reconnecting))
        assertThat(drawn()).isEmpty()
        show(aCallScreenState(PRESENT, isCameraOn = true, localVideo = OWN))
        runOnUiThread { isInPip = false }
        assertThat(drawn()).containsExactly(PEER, ME)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the assistant's page draws the assistant while it is in the call, not before nor after`() = call {
        show(page(CallStatus.Ringing, peer = null))
        assertThat(drawn()).isEmpty()
        val before = placed()
        show(page(CallStatus.Present(people = 0, agents = 1)))
        assertThat(drawn()).containsExactly(AGENT)
        assertThat(placed()).isEqualTo(before)
        show(page(CallStatus.Present(people = 0, agents = 1)).copy(localVideo = OWN))
        assertThat(drawn()).containsExactly(AGENT, ME)
        show(page(CallStatus.Ended(CallEnd.RemoteEnded, 60_000)))
        assertThat(drawn()).isEmpty()
        assertThat(placed()).isEqualTo(before)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the pill draws its assistant's voice and the second one's, a count nobody's, and never one that the stage draws`() = call {
        val mine = CapsuleAgent(AGENT, "Me · assistant", null)
        fun with(others: Int) = withAssistants(anAssistantsPillState(agent = mine, others = others))
        show(aCallScreenState(PRESENT, assistants = with(others = 0)))
        assertThat(drawn()).containsExactly(PEER, AGENT)
        show(aCallScreenState(PRESENT, assistants = with(others = 1)))
        assertThat(drawn()).containsExactly(PEER, AGENT, BOHDANS)
        show(aCallScreenState(PRESENT, assistants = with(others = 2)))
        assertThat(drawn()).containsExactly(PEER, AGENT)
        // The call is with somebody's assistant: its face is the stage's
        show(aCallScreenState(PRESENT, assistants = with(others = 0), peer = CallPeer(AGENT, isAgent = true)))
        assertThat(drawn()).containsExactly(AGENT)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `an event draws the voice of the assistant it is about, the pill under it nobody's`() = call {
        val assistants = withAssistants(anAssistantsPillState(agent = CapsuleAgent(AGENT, "Me · assistant", null)))
        val event = aCapsuleState(SpiralCapsuleEvent.Available("uk", AGENT, null), agent = CapsuleAgent(AGENT, "Me · assistant", null))
        show(aCallScreenState(PRESENT, assistants = assistants, capsule = event))
        assertThat(drawn()).containsExactly(PEER, AGENT)
        show(aCallScreenState(PRESENT, assistants = assistants))
        assertThat(drawn()).containsExactly(PEER, AGENT)
    }

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun `a group draws everybody it shows once, in faces and in pictures, and nobody who left in mid-word`() = call {
        for (hasVideo in listOf(false, true)) {
            show(group(listOf("@a:h", "@b:h", ME), hasVideo))
            assertWithMessage("video $hasVideo").that(drawn()).containsExactly("@a:h", "@b:h", ME)
            // The one on the stage speaks, then leaves; the next one takes the stage
            voices.levels["@a:h"] = LOUD
            mainClock.advanceTimeBy(600)
            voices.levels.clear()
            show(group(listOf("@b:h", ME), hasVideo))
            assertWithMessage("video $hasVideo").that(drawn()).containsExactly("@b:h", ME)
        }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the bar draws the loudest voice, and its words stay whole and still`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setContent {
            ProvideCallVoices(voices) {
                CallBar(
                    CallBarState("Mira", 0, end = null, isMuted = true, isMicrophoneBlocked = false, isRecording = true),
                    onClick = {},
                    elapsedRealtime = { 0 }
                )
            }
        }
        mainClock.advanceTimeBy(300)
        assertThat(drawn()).containsExactly(LOUDEST)
        val words = onNodeWithText("Mira", useUnmergedTree = true).getBoundsInRoot()
        val bar = onNodeWithContentDescription("Ongoing call with Mira. Tap to return.").getBoundsInRoot()
        assertThat((bar.bottom - bar.top).value).isWithin(0.5f).of(48f)
        voices.levels[LOUDEST] = LOUD
        mainClock.advanceTimeBy(600)
        assertThat(onNodeWithText("Mira", useUnmergedTree = true).getBoundsInRoot()).isEqualTo(words)
        assertThat(onNodeWithContentDescription("Ongoing call with Mira. Tap to return.").getBoundsInRoot()).isEqualTo(bar)
    }

    // What stands round a face or a tile clips what it holds: a scroll, a pager
    @Test
    @Config(qualifiers = "en-w360dp-h740dp-mdpi")
    fun `nothing cuts the voice of a person's face`() = call {
        show(aCallScreenState(PRESENT))
        val face = onNodeWithTag(CALL_FACE).getBoundsInRoot()
        val moved = moved(PEER)
        // The face itself is 10 dp inside its place
        assertThat(face.top.value + 10 - moved.minOf { it.second }).isAtLeast(18f)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp-mdpi")
    fun `nothing cuts the voice of the assistant's face`() = call {
        show(page(CallStatus.Present(people = 0, agents = 1)))
        val moved = moved(AGENT)
        val height = moved.maxOf { it.second } - moved.minOf { it.second }
        assertThat(height).isAtLeast(168 + 2 * 28)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp-mdpi")
    fun `nothing cuts the voice of a group's staged face`() = call {
        show(group(listOf("@a:h", "@b:h", ME), hasVideo = false))
        val moved = moved("@a:h")
        assertThat(moved.maxOf { it.second } - moved.minOf { it.second }).isAtLeast(120 + 2 * 18)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp-mdpi")
    fun `nothing cuts the edge of the strip's first and last pictures`() = call {
        val seats = listOf("@a:h", "@b:h", "@c:h", "@d:h", ME)
        show(group(seats, hasVideo = true))
        val first = onNodeWithContentDescription("b, Camera off").getBoundsInRoot()
        assertThat(first.left.value - moved("@b:h").minOf { it.first }).isAtLeast(1f)
        val last = onNodeWithContentDescription("You, Camera off").getBoundsInRoot()
        assertThat(moved(ME).maxOf { it.first } + 1 - last.right.value).isAtLeast(1f)
    }

    private fun call(test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setContent {
            ProvideCallVoices(voices) {
                CallScreenView(state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { 0 }, isInPip = isInPip) { source, _, modifier ->
                    Box(modifier.testTag(source.trackId))
                }
            }
        }
        mainClock.advanceTimeBy(1_000)
        test()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(next: CallScreenState) {
        runOnUiThread { state = next }
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    /** Who is drawn at rest: whoever one look asks for. */
    private fun AndroidComposeUiTest<ComponentActivity>.drawn(): List<String> {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        voices.asked.clear()
        mainClock.advanceTimeBy(100, ignoreFrameDuration = true)
        return voices.asked.toList()
    }

    /** The pixels, one to a dp, that the voice of [userId] changed in half a second and more of it. */
    private fun AndroidComposeUiTest<ComponentActivity>.moved(userId: String): Set<Pair<Int, Int>> {
        waitForIdle()
        val rest = onRoot().captureToImage().toPixelMap()
        voices.levels[userId] = LOUD
        mainClock.advanceTimeBy(600)
        val moved = buildSet {
            repeat(8) {
                mainClock.advanceTimeBy(200)
                addAll(differences(rest, onRoot().captureToImage().toPixelMap()))
            }
        }
        voices.levels.clear()
        mainClock.advanceTimeBy(3_000)
        assertThat(moved).isNotEmpty()
        return moved
    }

    private fun differences(one: PixelMap, other: PixelMap): List<Pair<Int, Int>> = buildList {
        for (x in 0 until one.width) {
            for (y in 0 until one.height) {
                val a = one[x, y]
                val b = other[x, y]
                if (abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.06f) add(x to y)
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.placed(): List<DpRect> =
        listOf(onNodeWithText(if (state.assistants.stage == null) "Mira Testova" else "Olena"), onNodeWithContentDescription("End call"))
            .map { it.getBoundsInRoot() }

    private fun page(status: CallStatus, peer: CallPeer? = CallPeer(AGENT, isAgent = true)) = aCallScreenState(
        status = status,
        title = "Olena · assistant",
        avatarId = AGENT,
        peer = peer,
        assistants = AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = true)),
    )

    private fun group(userIds: List<String>, hasVideo: Boolean): CallScreenState {
        val seats = userIds.map { userId ->
            SeatState(
                userId = userId,
                name = userId.drop(1).substringBefore(':').takeUnless { userId == ME },
                avatarName = userId,
                avatarUrl = null,
                isLocal = userId == ME,
                isSpeaking = false,
                isMuted = false,
                note = null,
                video = null,
                isStreamPaused = false,
                heardIn = null,
            )
        }
        return aCallScreenState(PRESENT, title = "Family", group = GroupCallState(seats.first(), seats.drop(1).toImmutableList(), hasVideo))
    }

    /** Remembers whose level was read. */
    private class Voices : CallVoiceLevels {
        val asked = mutableListOf<String>()
        val levels = mutableMapOf<String, Double>()

        override fun levelOf(userId: String): Double {
            asked += userId
            return levels[userId] ?: 0.0
        }

        override val loudest: Double get() = levelOf(LOUDEST)
    }

    private companion object {
        const val PEER = "@mira:spiral.md"
        const val ME = "@me:spiral.md"
        const val AGENT = "@assistant-me:spiral.md"
        const val BOHDANS = "@assistant-bohdan:spiral.md"
        const val LOUDEST = "loudest"
        const val LOUD = 0.1
        val PRESENT = CallStatus.Present(people = 2, agents = 0)
        val PICTURE = VideoSource("@mira:spiral.md:PIXEL", "TR_remote", isLocal = false)
        val OWN = VideoSource("@me:spiral.md:PHONE", "TR_local", isLocal = true)
    }
}
