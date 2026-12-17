/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** W3 § 14: who is typing, the names giving way before the ending. */
class SpiralHeaderSubtitleTest : RobolectricTest() {
    private fun typing(vararg names: String, expectedNames: String, expectedEnding: String) = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementTheme { SpiralHeaderSubtitle(HeaderLine.Typing(names.toList())) } }
        onNodeWithText(expectedNames).assertIsDisplayed()
        onNodeWithText(expectedEnding).assertIsDisplayed()
    }

    @Test
    fun `one person is typing`() = typing("Alice", expectedNames = "Alice", expectedEnding = " is typing")

    @Test
    fun `two people are typing`() = typing("Alice", "Bob", expectedNames = "Alice and Bob", expectedEnding = " are typing")

    @Test
    fun `three people name two and one other`() = typing("Alice", "Bob", "Carol", expectedNames = "Alice, Bob and 1 other", expectedEnding = " are typing")

    @Test
    fun `four people name two and two others`() =
        typing("Alice", "Bob", "Carol", "Dan", expectedNames = "Alice, Bob and 2 others", expectedEnding = " are typing")

    // Operator, 2026-12-13: typing is «silent, as on iOS», whose line is a label read on focus; «Connecting…» alone is said, once
    @Test
    fun `only «Connecting…» is announced, when it starts, and not as the line's first value`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Empty)
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        onAllNodes(live).assertCountEquals(0)
        // The members arrive as the chat opens: said on every opening, if it were announced
        line = HeaderLine.Members(2)
        onNodeWithText("2 Members").assertIsDisplayed()
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.Typing(listOf("Alice"))
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.Members(3)
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.Connecting
        onAllNodes(live).assertCountEquals(1)
        // Its end, back to what the chat is, is silent
        line = HeaderLine.Members(3)
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.TypingInDm
        onAllNodes(live).assertCountEquals(0)
    }

    @Test
    fun `a direct chat's presence is never announced, as it moves on each minute`() = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<HeaderLine>(HeaderLine.Empty)
        setContent { ElementTheme { SpiralHeaderSubtitle(line) } }
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        line = HeaderLine.PresenceLine(PresenceText.Online)
        onNodeWithText("online").assertIsDisplayed()
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.PresenceLine(PresenceText.MinutesAgo(1))
        onNodeWithText("last seen 1 minute ago").assertIsDisplayed()
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.PresenceLine(PresenceText.MinutesAgo(2))
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.Typing(listOf("Alice"))
        onAllNodes(live).assertCountEquals(0)
        line = HeaderLine.Connecting
        onAllNodes(live).assertCountEquals(1)
    }

    @Test
    fun `members from one, singular and plural`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementTheme { SpiralHeaderSubtitle(HeaderLine.Members(1)) } }
        onNodeWithText("1 Member").assertIsDisplayed()
    }
}
