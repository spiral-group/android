/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The cold start's curtain (cold-start-research.md § 4): it stays over the logo screens and leaves once its screen is there. */
class SpiralLaunchCurtainTest : RobolectricTest() {
    private enum class Beneath { Logo, ChatsWaiting, ChatsReady, LogoOverReadyChats, TextWaiting, TextReady, StartScreen, Other }

    private var curtain: SpiralLaunchCurtain? = null

    private fun AndroidComposeUiTest<ComponentActivity>.show(beneath: MutableState<Beneath>, isLaunch: Boolean = true) {
        mainClock.autoAdvance = false
        setContent {
            ElementPreview {
                SpiralLaunchCurtainHost(isLaunch = isLaunch) {
                    curtain = LocalSpiralLaunchCurtain.current
                    Screen(beneath.value)
                }
            }
        }
        mainClock.advanceTimeByFrame()
    }

    @Composable
    private fun Screen(beneath: Beneath) {
        when (beneath) {
            Beneath.Logo -> SpiralLogoScreen()
            Beneath.ChatsWaiting -> SpiralLaunchContentReady(isReady = false)
            Beneath.ChatsReady -> SpiralLaunchContentReady(isReady = true)
            // A logo screen still there as the chats come, as in a transition between the two
            Beneath.LogoOverReadyChats -> Box {
                SpiralLaunchContentReady(isReady = true)
                SpiralLogoScreen()
            }
            Beneath.TextWaiting -> Box {
                SpiralLaunchContentReady(isReady = false)
                Text("beneath")
            }
            Beneath.TextReady -> Box {
                SpiralLaunchContentReady(isReady = true)
                Text("beneath")
            }
            Beneath.StartScreen -> Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 16.dp, top = 40.dp)
                        .size(32.dp)
                        .spiralLaunchTarget(LocalSpiralLaunchCurtain.current)
                        .testTag(TARGET)
                )
            }
            Beneath.Other -> Text("other")
        }
    }

    /** Shown from the next frame on: the test's write is told to the composition at once, not at its next idle. */
    private fun MutableState<Beneath>.set(screen: Beneath) {
        value = screen
        Snapshot.sendApplyNotifications()
    }

    /** A few frames, far less than the hand-off. */
    private fun AndroidComposeUiTest<ComponentActivity>.fewFrames() = mainClock.advanceTimeBy(160)

    private fun AndroidComposeUiTest<ComponentActivity>.afterHandOff() {
        mainClock.advanceTimeBy(LAUNCH_STEADY_CAP_MILLIS + LAUNCH_HAND_OFF_MILLIS + 100L)
        waitForIdle()
    }

    @Test
    fun `it stays as long as only logo screens are beneath, and they leave the tile to it`() = runAndroidComposeUiTest<ComponentActivity> {
        show(mutableStateOf(Beneath.Logo))
        mainClock.advanceTimeBy(5_000)
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertExists()
        assertThat(curtain!!.handOff).isNull()
        assertThat(curtain!!.holders).isEqualTo(1)
    }

    @Test
    fun `the chats being there fade it away, without waiting for the logo beneath to go`() = runAndroidComposeUiTest<ComponentActivity> {
        val beneath = mutableStateOf(Beneath.Logo)
        show(beneath)
        beneath.set(Beneath.ChatsWaiting)
        mainClock.advanceTimeBy(1_000)
        // The chats' first frames show nothing yet: it stays, and holds the logo
        assertThat(curtain!!.handOff).isNull()
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertExists()
        beneath.set(Beneath.ChatsReady)
        // Not at once: the chats may still be building, and the hand-off waits for frames on time
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertThat(curtain!!.handOff).isNull()
        fewFrames()
        assertThat(curtain!!.handOff).isEqualTo(LaunchHandOff.FadeAway)
        afterHandOff()
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
        assertThat(curtain!!.isOnScreen).isFalse()
    }

    @Test
    fun `the start screen's tile takes the logo in, and shows only once it has landed`() = runAndroidComposeUiTest<ComponentActivity> {
        val beneath = mutableStateOf(Beneath.Logo)
        show(beneath)
        beneath.set(Beneath.StartScreen)
        fewFrames()
        assertThat(curtain!!.handOff).isEqualTo(LaunchHandOff.MoveIntoTarget)
        assertThat(curtain!!.target).isNotNull()
        // Hidden while the moving tile is on its way
        assertThat(curtain!!.isOnScreen).isTrue()
        afterHandOff()
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
        assertThat(curtain!!.isOnScreen).isFalse()
    }

    @Test
    fun `any other screen still gets rid of it`() = runAndroidComposeUiTest<ComponentActivity> {
        val beneath = mutableStateOf(Beneath.Logo)
        show(beneath)
        beneath.set(Beneath.Other)
        fewFrames()
        assertThat(curtain!!.handOff).isEqualTo(LaunchHandOff.FadeAway)
        afterHandOff()
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
    }

    @Test
    fun `a logo screen that comes and goes within the frames of a turn doesn't end it`() = runAndroidComposeUiTest<ComponentActivity> {
        val beneath = mutableStateOf(Beneath.Logo)
        show(beneath)
        // One owner leaves, the next comes a frame later
        beneath.set(Beneath.Other)
        mainClock.advanceTimeByFrame()
        beneath.set(Beneath.Logo)
        mainClock.advanceTimeBy(1_000)
        assertThat(curtain!!.handOff).isNull()
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertExists()
    }

    @Test
    fun `a logo screen under the curtain draws no tile of its own, and draws it once the curtain has gone`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val beneath = mutableStateOf(Beneath.Logo)
            show(beneath)
            fewFrames()
            // The curtain's tile alone
            onAllNodesWithTag(SPIRAL_LOGO_TILE_TAG).assertCountEquals(1)
            beneath.set(Beneath.LogoOverReadyChats)
            fewFrames()
            assertThat(curtain!!.handOff).isEqualTo(LaunchHandOff.FadeAway)
            onAllNodesWithTag(SPIRAL_LOGO_TILE_TAG).assertCountEquals(1)
            afterHandOff()
            onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
            // The logo screen's own, now that nothing draws it over it
            onAllNodesWithTag(SPIRAL_LOGO_TILE_TAG).assertCountEquals(1)
        }

    @Test
    fun `nothing is there for TalkBack while the curtain waits, the curtain neither, and the screen is from the hand-off on`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val beneath = mutableStateOf(Beneath.TextWaiting)
            show(beneath)
            fewFrames()
            val loading = activity!!.getString(CommonStrings.common_loading)
            onAllNodesWithText("beneath").assertCountEquals(0)
            onAllNodesWithContentDescription(loading).assertCountEquals(0)
            beneath.set(Beneath.TextReady)
            fewFrames()
            assertThat(curtain!!.handOff).isEqualTo(LaunchHandOff.FadeAway)
            onAllNodesWithContentDescription(loading).assertCountEquals(0)
            onAllNodesWithText("beneath").assertCountEquals(1)
        }

    // 1.0.5 (operator 2026-12-13): TalkBack hears nothing of a screen hidden under the curtain, so a slow start says so, once
    @Test
    fun `a slow start says Loading once, from the wait mark until its screen comes, and the screen is there after`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val beneath = mutableStateOf(Beneath.TextWaiting)
            show(beneath)
            val loading = activity!!.getString(CommonStrings.common_loading)
            val saying = hasContentDescription(loading) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
            mainClock.advanceTimeBy(2_800)
            onAllNodes(saying).assertCountEquals(0)
            mainClock.advanceTimeBy(400)
            onAllNodes(saying).assertCountEquals(1)
            // Said once: it stays the same while the wait goes on
            mainClock.advanceTimeBy(5_000)
            onAllNodes(saying).assertCountEquals(1)
            beneath.set(Beneath.TextReady)
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            // Silent as soon as the screen is there, before the logo has gone
            assertThat(curtain!!.isOnScreen).isTrue()
            onAllNodes(saying).assertCountEquals(0)
            onAllNodesWithContentDescription(loading).assertCountEquals(0)
            afterHandOff()
            onAllNodes(saying).assertCountEquals(0)
            onAllNodesWithText("beneath").assertCountEquals(1)
        }

    @Test
    fun `a start whose screen comes before the wait mark says nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        val beneath = mutableStateOf(Beneath.TextWaiting)
        show(beneath)
        val loading = activity!!.getString(CommonStrings.common_loading)
        mainClock.advanceTimeBy(2_900)
        beneath.set(Beneath.TextReady)
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(200)
        // Past the mark, the logo still leaving
        assertThat(curtain!!.isOnScreen).isTrue()
        onAllNodesWithContentDescription(loading).assertCountEquals(0)
        afterHandOff()
        onAllNodesWithContentDescription(loading).assertCountEquals(0)
    }

    @Test
    fun `no launch, no curtain`() = runAndroidComposeUiTest<ComponentActivity> {
        show(mutableStateOf(Beneath.Logo), isLaunch = false)
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
        assertThat(curtain).isNull()
    }

    private companion object {
        const val TARGET = "target"
    }
}
