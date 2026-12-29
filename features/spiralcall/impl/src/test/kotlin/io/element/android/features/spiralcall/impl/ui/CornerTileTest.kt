/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantStageState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.features.spiralcall.impl.ui.assistants.SheetText
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The small picture of a video call and of the assistant's page: a tap swaps it with the large one, a drag takes it to any corner. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CornerTileTest : RobolectricTest() {
    private val events = mutableListOf<CallScreenEvent>()
    private val shown = mutableListOf<Pair<String, VideoLook>>()

    /** How each picture on the screen is drawn. */
    private val looks: Map<String, VideoLook> get() = shown.also { assertThat(it.map { (track, _) -> track }).containsNoDuplicates() }.toMap()
    private var state by mutableStateOf(call())
    private var isInPip by mutableStateOf(false)

    // iOS's vectors (`NativeCallCornerTileTests`)
    @Test
    fun `the tile lands in the corner its drag was headed for, the end being on the left from right to left`() {
        fun corner(from: TileCorner, x: Int, y: Int, isRightToLeft: Boolean = false) =
            nearestCorner(from, Offset(x.toFloat(), y.toFloat()), IntSize(378, 500), IntSize(104, 156), isRightToLeft)
        assertThat(corner(TileCorner.TopEnd, -40, 30)).isEqualTo(TileCorner.TopEnd)
        assertThat(corner(TileCorner.TopEnd, 0, 0, isRightToLeft = true)).isEqualTo(TileCorner.TopEnd)
        assertThat(corner(TileCorner.TopEnd, -250, 0)).isEqualTo(TileCorner.TopStart)
        assertThat(corner(TileCorner.TopEnd, 0, 300)).isEqualTo(TileCorner.BottomEnd)
        assertThat(corner(TileCorner.BottomStart, 260, -300)).isEqualTo(TileCorner.TopEnd)
        assertThat(corner(TileCorner.TopEnd, 250, 0, isRightToLeft = true)).isEqualTo(TileCorner.TopStart)
        assertThat(corner(TileCorner.TopStart, -250, 300, isRightToLeft = true)).isEqualTo(TileCorner.BottomEnd)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `a tap swaps the two pictures and nothing else, ours mirrored in both places and theirs in neither`() = screen {
        assertThat(looks).containsExactly(REMOTE, VideoLook(mirror = false, inFrame = false), OWN, VideoLook(mirror = true, inFrame = true))
        val small = bounds(OWN)
        onNodeWithContentDescription("You").performClick()
        waitForIdle()
        assertThat(looks).containsExactly(REMOTE, VideoLook(mirror = false, inFrame = true), OWN, VideoLook(mirror = true, inFrame = false))
        assertThat(bounds(REMOTE)).isEqualTo(small)
        // Now it is them who the tile says, and a tap there swaps back
        tile("Mira Testova").performClick()
        waitForIdle()
        assertThat(bounds(OWN)).isEqualTo(small)
        assertThat(events).isEmpty()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `to a screen reader it is a button that says what a tap does, and nothing while there is nobody to swap with`() = screen {
        val config = onNodeWithContentDescription("You").fetchSemanticsNode().config
        assertThat(config[SemanticsProperties.Role]).isEqualTo(Role.Button)
        assertThat(config[SemanticsActions.OnClick].label).isEqualTo("Swap which picture is large")
        // We ring them, our camera on
        show(aCallScreenState(CallStatus.Ringing, isCameraOn = true, localVideo = OWN_SOURCE))
        onNodeWithContentDescription("You").assertDoesNotExist()
        onNodeWithTag(OWN, useUnmergedTree = true).performTouchInput {
            down(center)
            up()
        }
        waitForIdle()
        assertThat(looks.getValue(OWN).inFrame).isTrue()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `a drag moves it and swaps nothing, a short one brings it back`() = screen {
        val home = bounds(OWN)
        drag("You", x = -30f, y = -30f)
        assertThat(bounds(OWN)).isEqualTo(home)
        drag("You", x = -900f, y = -40f)
        assertThat(bounds(OWN).left).isLessThan(home.left)
        assertThat(bounds(OWN).top).isEqualTo(home.top)
        drag("You", x = 30f, y = -2_000f)
        assertThat(bounds(OWN).top).isLessThan(home.top)
        assertThat(looks.getValue(OWN).inFrame).isTrue()
        assertThat(events).isEmpty()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the system taking the gesture, for Back at the edge, leaves it in its corner`() = screen {
        val home = bounds(OWN)
        onNodeWithContentDescription("You").performTouchInput {
            down(center)
            moveBy(Offset(-200f, 0f))
            cancel()
        }
        waitForIdle()
        assertThat(bounds(OWN)).isEqualTo(home)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `it covers nothing in any corner`() = coversNothing()

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp", fontScale = 2f)
    fun `it covers nothing on the narrowest phone at 200 %`() = coversNothing()

    @Test
    @Config(qualifiers = "ar-w360dp-h740dp", fontScale = 2f)
    fun `it covers nothing from right to left at 200 %`() = coversNothing()

    @Test
    @Config(qualifiers = "en-w640dp-h312dp-land")
    fun `it covers nothing on its side`() = coversNothing()

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `over our picture the page's line and the tile stand apart`() = lineAndTile()

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp", fontScale = 2f)
    fun `over our picture the line and the tile stand apart, 320 dp at 200 %`() = lineAndTile()

    @Test
    @Config(qualifiers = "en-w760dp-h360dp-land", fontScale = 2f)
    fun `over our picture the line and the tile stand apart, on its side at 200 %`() = lineAndTile()

    private fun lineAndTile() {
        val recording = AssistantStageState.unknown(hasButton = true)
            .copy(status = SheetText.of(SpiralStrings.screen_native_call_agent_block_recording), isNotDelivered = true)
        screen(page().copy(assistants = AssistantsUiState.NONE.copy(stage = recording))) {
            onNodeWithContentDescription(activity!!.getString(CommonStrings.common_you)).performClick()
            waitForIdle()
            val tile = tile("Olena · assistant").getUnclippedBoundsInRoot()
            assertThat((tile.bottom - tile.top).value).isAtLeast(48f)
            for (line in listOf(SpiralStrings.screen_native_call_agent_block_recording, SpiralStrings.screen_native_call_agent_block_not_delivered)) {
                assertThat(overlap(onNodeWithText(activity!!.getString(line), useUnmergedTree = true).getBoundsInRoot(), tile)).isFalse()
            }
        }
    }

    /** The way back, the controls, the pill and what grows out of it; in all four corners, on both of its screens. */
    private fun coversNothing() {
        for (isPage in listOf(false, true)) {
            screen(if (isPage) page() else call().copy(assistants = withAssistants(anAssistantsPillState()))) {
                val name = activity!!.getString(CommonStrings.common_you)
                for ((x, y) in listOf(0f to 0f, 3_000f to 0f, 0f to -3_000f, -3_000f to 0f, 0f to 3_000f)) {
                    if (x != 0f || y != 0f) drag(name, x, y)
                    for (event in listOf(null, AVAILABLE)) {
                        show(state.copy(capsule = event))
                        val tile = onNodeWithTag(OWN, useUnmergedTree = true).getUnclippedBoundsInRoot()
                        val others = listOfNotNull(
                            SpiralStrings.a11y_native_call_minimize,
                            SpiralStrings.screen_native_call_control_mute,
                            SpiralStrings.a11y_native_call_end,
                            SpiralStrings.screen_native_call_agent_pill_your_assistant.takeIf { !isPage && event == null },
                        ).map { onNodeWithContentDescription(activity!!.getString(it)).getBoundsInRoot() } +
                            listOfNotNull(
                                event?.let { onNodeWithText(activity!!.getString(SpiralStrings.screen_native_call_capsule_listen)).getBoundsInRoot() }
                            )
                        for (other in others) assertWithMessage("page $isPage, $x, $y, $event: $tile over $other").that(overlap(tile, other)).isFalse()
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the corner and the swap last through a rotation, and through the floating window, which has nothing of the tile`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val rotation = StateRestorationTester(this)
            rotation.setContent { Screen() }
            drag("You", x = -900f, y = -2_000f)
            onNodeWithContentDescription("You").performClick()
            waitForIdle()
            val small = bounds(REMOTE)
            rotation.emulateSaveAndRestore()
            waitForIdle()
            assertThat(bounds(REMOTE)).isEqualTo(small)
            runOnUiThread { isInPip = true }
            waitForIdle()
            onNodeWithTag(OWN, useUnmergedTree = true).assertDoesNotExist()
            assertThat(looks.mapValues { it.value.copy(meanwhile = null) }).containsExactly(REMOTE, VideoLook(mirror = false, inFrame = false))
            runOnUiThread { isInPip = false }
            waitForIdle()
            assertThat(bounds(REMOTE)).isEqualTo(small)
        }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `a swap ends when their picture comes or really goes, not while it flickers`() = screen {
        onNodeWithContentDescription("You").performClick()
        mainClock.autoAdvance = false
        show(call(hasPicture = false))
        mainClock.advanceTimeBy(1_000)
        show(call())
        mainClock.advanceTimeBy(5_000)
        assertThat(looks.getValue(OWN).inFrame).isFalse()

        show(call(hasPicture = false))
        mainClock.advanceTimeBy(5_000)
        assertThat(looks.getValue(OWN).inFrame).isTrue()

        onNodeWithContentDescription("You").performClick()
        mainClock.advanceTimeBy(1_000)
        assertThat(looks.getValue(OWN).inFrame).isFalse()
        show(call())
        mainClock.advanceTimeBy(1_000)
        assertThat(looks.getValue(OWN).inFrame).isTrue()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the call's end takes the tile, and the large picture is theirs to say`() = screen {
        onNodeWithContentDescription("You").performClick()
        waitForIdle()
        show(aCallScreenState(CallStatus.Ended(CallEnd.RemoteEnded, 60_000), signalBars = null))
        assertThat(looks).isEmpty()
        onNodeWithText("Mira Testova").assertExists()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `on the assistant's page a tap fills the screen with our picture, its name in the head, and back, and a person who joins ends it`() = screen(page()) {
        val small = bounds(OWN)
        val end = onNodeWithContentDescription("End call").getBoundsInRoot()
        onNodeWithText("Olena").assertExists()
        onNodeWithContentDescription("You").performClick()
        waitForIdle()
        assertThat(bounds(OWN).right - bounds(OWN).left).isGreaterThan(small.right - small.left)
        assertThat(looks.getValue(OWN).mirror).isTrue()
        onNodeWithText("Olena · assistant").assertExists()
        assertThat(onNodeWithContentDescription("End call").getBoundsInRoot()).isEqualTo(end)
        tile("Olena · assistant").performClick()
        waitForIdle()
        assertThat(bounds(OWN)).isEqualTo(small)

        onNodeWithContentDescription("You").performClick()
        waitForIdle()
        show(call(hasPicture = false))
        assertThat(looks.getValue(OWN).inFrame).isTrue()
        onNodeWithText("Mira Testova").assertExists()
    }

    private fun screen(first: CallScreenState = call(), test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        state = first
        setContent { Screen() }
        waitForIdle()
        test()
    }

    @Composable
    private fun Screen() = CallScreenView(
        state = state.copy(eventSink = events::add),
        onMinimise = {},
        onOpenSettings = {},
        elapsedRealtime = { 0 },
        isInPip = isInPip,
    ) { source, look, modifier ->
        DisposableEffect(source, look) {
            shown += source.trackId to look
            onDispose { shown -= source.trackId to look }
        }
        Box(modifier.testTag(source.trackId))
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(next: CallScreenState) {
        runOnUiThread { state = next }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.bounds(track: String): DpRect =
        onNodeWithTag(track, useUnmergedTree = true).getBoundsInRoot()

    /** The large picture says the same person's name elsewhere: the tile is the one that can be tapped. */
    private fun AndroidComposeUiTest<ComponentActivity>.tile(name: String) = onNode(
        hasContentDescription(name) and hasClickAction()
    )

    private fun AndroidComposeUiTest<ComponentActivity>.drag(name: String, x: Float, y: Float) {
        onNodeWithContentDescription(name).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(x / 10, y / 10)) }
            // Held still before it is let go: no throw
            repeat(10) { move(delayMillis = 50) }
            up()
        }
        waitForIdle()
    }

    private fun overlap(one: DpRect, other: DpRect) =
        one.left < other.right && other.left < one.right && one.top < other.bottom && other.top < one.bottom

    private fun call(hasPicture: Boolean = true) = aCallScreenState(
        CallStatus.Present(people = 2, agents = 0),
        isCameraOn = true,
        remoteVideo = VideoSource("@mira:spiral.md:PIXEL", REMOTE, isLocal = false).takeIf { hasPicture },
        localVideo = OWN_SOURCE,
    )

    private fun page() = aCallScreenState(
        CallStatus.Present(people = 0, agents = 1),
        title = "Olena · assistant",
        isCameraOn = true,
        localVideo = OWN_SOURCE,
        peer = CallPeer("@assistant-me:spiral.md", isAgent = true),
        assistants = AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = true)),
    )

    private companion object {
        const val REMOTE = "TR_remote"
        const val OWN = "TR_local"
        val OWN_SOURCE = VideoSource("@me:spiral.md:PHONE", OWN, isLocal = true)
    }
}
