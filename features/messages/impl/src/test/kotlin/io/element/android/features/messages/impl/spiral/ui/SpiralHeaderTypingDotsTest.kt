/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The header's typing line starts with moving dots, in the accent: only that line, at a constant width, read by TalkBack once. */
class SpiralHeaderTypingDotsTest : RobolectricTest() {
    @Test
    fun `the dots show on the typing lines only`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Empty)
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        val expected = listOf(
            HeaderLine.Empty to 0,
            HeaderLine.Members(4) to 0,
            HeaderLine.PresenceLine(PresenceText.Online) to 0,
            HeaderLine.TypingInDm to 1,
            HeaderLine.Typing(listOf("Alice")) to 1,
            HeaderLine.Typing(listOf("Alice", "Bob", "Carol")) to 1,
        )
        expected.forEach { (value, count) ->
            line = value
            onAllNodesWithTag(TYPING_DOTS_TAG, useUnmergedTree = true).assertCountEquals(count)
        }
    }

    @Test
    fun `a direct chat's line says typing, its dots standing for the ellipsis, which is not drawn`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementTheme { SpiralHeaderSubtitle(HeaderLine.TypingInDm) } }
        onNodeWithText("typing").assertIsDisplayed()
        onAllNodesWithText("…", substring = true, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithText(".", substring = true, useUnmergedTree = true).assertCountEquals(0)
        onNodeWithTag(TYPING_DOTS_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the typing line keeps its width and its words while the dots move, and isn't announced`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Members(2))
        setContent { ElementTheme { SpiralHeaderSubtitle(line, modifier = Modifier.testTag("line")) } }
        onNodeWithText("2 Members").assertIsDisplayed()
        // The dots never rest, so the clock is moved by hand from here
        mainClock.autoAdvance = false
        line = HeaderLine.Typing(listOf("Alice"))
        Snapshot.sendApplyNotifications()
        // Past the line's crossfade from the members (220 ms): from here only the dots move
        mainClock.advanceTimeBy(300)
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        val dots = onNodeWithTag(TYPING_DOTS_TAG, useUnmergedTree = true)
        val firstDots = dots.getBoundsInRoot()
        val firstLine = onNodeWithTag("line").getBoundsInRoot()
        val firstTree = onRoot(useUnmergedTree = true).printToString()
        repeat(20) {
            mainClock.advanceTimeBy(100)
            assertThat(dots.getBoundsInRoot()).isEqualTo(firstDots)
            assertThat(onNodeWithTag("line").getBoundsInRoot()).isEqualTo(firstLine)
            // Nothing a screen reader is told changes from frame to frame
            assertThat(onRoot(useUnmergedTree = true).printToString()).isEqualTo(firstTree)
            // Silent, as on iOS (operator, 2026-12-13): read when the line is focused
            onAllNodes(live).assertCountEquals(0)
        }
        onNodeWithText(" is typing").assertIsDisplayed()
    }

    @Test
    fun `the dots stand before the words, in either direction`() = runAndroidComposeUiTest<ComponentActivity> {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ElementTheme { SpiralHeaderSubtitle(HeaderLine.TypingInDm, modifier = Modifier.width(300.dp)) }
            }
        }
        val dots = onNodeWithTag(TYPING_DOTS_TAG, useUnmergedTree = true)
        assertThat(dots.getBoundsInRoot().right).isAtMost(onNodeWithText("typing").getBoundsInRoot().left)
        direction = LayoutDirection.Rtl
        assertThat(dots.getBoundsInRoot().left).isAtLeast(onNodeWithText("typing").getBoundsInRoot().right)
    }

    @Test
    fun `who is typing is drawn in the accent, readable on the header in light and in dark`() = runAndroidComposeUiTest<ComponentActivity> {
        var theme by mutableStateOf(Theme.Light)
        var accent = Color.Unspecified
        var header = Color.Unspecified
        setContent {
            ElementTheme(theme = theme, applySystemBarsUpdate = false) {
                accent = ElementTheme.colors.textActionAccent
                // The header is a TopAppBar on its default colours
                header = TopAppBarDefaults.topAppBarColors().containerColor
                SpiralHeaderSubtitle(HeaderLine.Typing(listOf("Alice")))
            }
        }
        listOf(Theme.Light, Theme.Dark).forEach { value ->
            theme = value
            waitForIdle()
            listOf("Alice", " is typing").forEach { words -> assertThat(drawnColour(words)).isEqualTo(accent) }
            assertThat(contrast(accent, header)).isAtLeast(4.5f)
        }
    }

    @Test
    fun `the wave's frames recompose neither the header line nor its dots`() = runAndroidComposeUiTest<ComponentActivity> {
        // The wave runs only on a clock moved by hand, from the start
        mainClock.autoAdvance = false
        var lineCompositions = 0
        var dotsCompositions = 0
        setContent {
            ElementTheme {
                SpiralHeaderSubtitle(HeaderLine.Typing(listOf("Alice")), modifier = Modifier.onEachComposition { lineCompositions++ })
                TypingDots(
                    ElementTheme.typography.fontBodySmRegular,
                    ElementTheme.colors.textActionAccent,
                    Modifier.onEachComposition { dotsCompositions++ },
                )
            }
        }
        mainClock.advanceTimeBy(100)
        val lineBefore = lineCompositions
        val dotsBefore = dotsCompositions
        assertThat(dotsBefore).isAtLeast(1)
        repeat(30) { mainClock.advanceTimeBy(100) }
        assertThat(lineCompositions).isEqualTo(lineBefore)
        assertThat(dotsCompositions).isEqualTo(dotsBefore)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.drawnColour(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }
}

/** Counts the compositions of the composable this modifier is given to: each sets its modifier again, which never equals the last. */
private fun Modifier.onEachComposition(count: () -> Unit) = then(CountCompositions(count))

private class CountCompositions(private val count: () -> Unit) : ModifierNodeElement<CountCompositions.Node>() {
    class Node : Modifier.Node()

    override fun create(): Node {
        count()
        return Node()
    }

    override fun update(node: Node) = count()

    // Unequal to every element, the last one included, so that every composition updates it
    @Suppress("EqualsAlwaysReturnsTrueOrFalse")
    override fun equals(other: Any?) = false

    override fun hashCode() = 0
}
