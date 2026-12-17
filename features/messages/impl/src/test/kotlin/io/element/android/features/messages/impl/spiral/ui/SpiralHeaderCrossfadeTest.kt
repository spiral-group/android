/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * The header's status line crossfades between its states (operator, 2026-12-12, as on iOS) in 220 ms, every change of its words
 * included, while who is typing keeps one place; only the text fades, its place keeps its size; «Connecting…» replaces the line in
 * grey, with no dots. The system's animator scale governs the length, as for every Compose animation, so it isn't tested here.
 */
class SpiralHeaderCrossfadeTest : RobolectricTest() {
    @Test
    fun `the crossfade runs 220 ms`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.PresenceLine(PresenceText.Online))
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        waitForIdle()
        mainClock.autoAdvance = false
        line = HeaderLine.TypingInDm
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeBy(100)
        // Halfway, the old line is still there, fading out, and TalkBack reads only the new one
        onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(1)
        onAllNodesWithText("online").assertCountEquals(0)
        mainClock.advanceTimeBy(90)
        onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(1)
        mainClock.advanceTimeBy(70)
        onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the crossfade is 220 ms`() {
        assertThat(HEADER_CROSSFADE_MILLIS).isEqualTo(220)
    }

    @Test
    fun `a new minute of last seen crossfades`() = assertCrossfades(
        HeaderLine.PresenceLine(PresenceText.MinutesAgo(1)),
        HeaderLine.PresenceLine(PresenceText.MinutesAgo(2)),
    )

    @Test
    fun `a new member count crossfades`() = assertCrossfades(HeaderLine.Members(4), HeaderLine.Members(5))

    @Test
    fun `new names of who is typing change in place, and the dots keep their wave`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Typing(listOf("Alice")))
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(500)
        listOf(HeaderLine.Typing(listOf("Alice", "Bob")), HeaderLine.Typing(listOf("Bob")), HeaderLine.TypingInDm).forEach { next ->
            line = next
            Snapshot.sendApplyNotifications()
            repeat(4) {
                mainClock.advanceTimeBy(50)
                onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(0)
                onAllNodesWithTag(TYPING_DOTS_TAG, useUnmergedTree = true).assertCountEquals(1)
            }
        }
    }

    @Test
    fun `after a room opened while connecting, its return is silent and connecting again is announced`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var line by mutableStateOf<HeaderLine>(HeaderLine.Connecting)
            setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
            val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
            onAllNodes(live).assertCountEquals(0)
            line = HeaderLine.Members(4)
            onAllNodes(live).assertCountEquals(0)
            mainClock.autoAdvance = false
            line = HeaderLine.Connecting
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(100)
            // One live region while the lines cross, and the line fading out says nothing
            onAllNodes(live, useUnmergedTree = true).assertCountEquals(1)
            onAllNodes(isLeaving and live, useUnmergedTree = true).assertCountEquals(0)
            mainClock.advanceTimeBy(400)
            onAllNodes(live).assertCountEquals(1)
        }

    @Test
    fun `every kind of change crossfades`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Members(4))
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        waitForIdle()
        mainClock.autoAdvance = false
        listOf(
            HeaderLine.Typing(listOf("Alice")),
            HeaderLine.Members(4),
            HeaderLine.Connecting,
            HeaderLine.PresenceLine(PresenceText.Online),
            HeaderLine.PresenceLine(PresenceText.MinutesAgo(5)),
            HeaderLine.TypingInDm,
            HeaderLine.Connecting,
            HeaderLine.PresenceLine(PresenceText.MinutesAgo(5)),
        ).forEach { next ->
            line = next
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(64)
            onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(1)
            mainClock.advanceTimeBy(400)
            onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test
    fun `the line keeps its height and the title doesn't move while it fades`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Members(4))
        setContent {
            ElementTheme {
                Column(Modifier.width(240.dp)) {
                    Text("Design team", modifier = Modifier.testTag("title"))
                    SpiralHeaderSubtitle(line, modifier = Modifier.testTag("line"))
                }
            }
        }
        waitForIdle()
        val title = onNodeWithTag("title").getBoundsInRoot()
        val height = onNodeWithTag("line").getBoundsInRoot().let { it.bottom - it.top }
        mainClock.autoAdvance = false
        listOf(HeaderLine.Typing(listOf("Alice", "Bob")), HeaderLine.Connecting, HeaderLine.Empty, HeaderLine.Members(4)).forEach { next ->
            line = next
            Snapshot.sendApplyNotifications()
            repeat(6) {
                mainClock.advanceTimeBy(40)
                onNodeWithTag("line").assertHeightIsEqualTo(height)
                assertThat(onNodeWithTag("title").getBoundsInRoot()).isEqualTo(title)
            }
        }
    }

    @Test
    fun `connecting reads in grey, with no dots`() = runAndroidComposeUiTest<ComponentActivity> {
        var secondary = Color.Unspecified
        setContent {
            ElementTheme {
                secondary = ElementTheme.colors.textSecondary
                SpiralHeaderSubtitle(HeaderLine.Connecting)
            }
        }
        val text = activity!!.getString(SpiralStrings.screen_room_header_connecting)
        assertThat(text).isEqualTo("Connecting…")
        onNodeWithText(text).assertIsDisplayed()
        onAllNodesWithTag(TYPING_DOTS_TAG, useUnmergedTree = true).assertCountEquals(0)
        assertThat(drawnColour(text)).isEqualTo(secondary)
    }

    @Test
    fun `connecting that comes later is announced`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.PresenceLine(PresenceText.Online))
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.Connecting
        onAllNodes(live).assertCountEquals(1)
    }

    @Test
    fun `a room opened while connecting doesn't announce it`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementTheme { SpiralHeaderSubtitle(HeaderLine.Connecting) } }
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        onAllNodes(live).assertCountEquals(0)
    }

    private fun assertCrossfades(from: HeaderLine, to: HeaderLine) = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf(from)
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        waitForIdle()
        mainClock.autoAdvance = false
        line = to
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeBy(100)
        onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(1)
        mainClock.advanceTimeBy(400)
        onAllNodes(isLeaving, useUnmergedTree = true).assertCountEquals(0)
    }

    /** The line fading out: its texts are cleared, so TalkBack doesn't read it. */
    private val isLeaving = SemanticsMatcher("is the line fading out") { it.config.isClearingSemantics }

    private fun AndroidComposeUiTest<ComponentActivity>.drawnColour(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }
}
