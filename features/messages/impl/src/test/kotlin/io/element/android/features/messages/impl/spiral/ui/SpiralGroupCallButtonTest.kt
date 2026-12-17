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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** A group room's one call button and its voice/video menu (P2, operator 2026-12-12), beyond the header's acceptance tests. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralGroupCallButtonTest : RobolectricTest() {
    @Test
    fun `the menu closes after Voice call`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setButton(onStartCall = { calls += it })
        onNodeWithContentDescription(string(CommonStrings.a11y_start_call)).performClick()
        onNodeWithText(string(CommonStrings.action_voice_call)).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(true)
        assertMenuClosed()
    }

    @Test
    fun `the menu closes after Video call`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setButton(onStartCall = { calls += it })
        onNodeWithContentDescription(string(CommonStrings.a11y_start_call)).performClick()
        onNodeWithText(string(CommonStrings.action_video_call)).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(false)
        assertMenuClosed()
    }

    @Test
    fun `a person who may not start a call gets a disabled button that opens no menu`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setButton(canStartCall = false, onStartCall = { calls += it })
        onNodeWithContentDescription(string(CommonStrings.a11y_start_call)).assertIsNotEnabled().performClick()
        waitForIdle()
        assertMenuClosed()
        assertThat(calls).isEmpty()
    }

    @Test
    fun `the button has a 48 dp touch target`() = runAndroidComposeUiTest<ComponentActivity> {
        setButton()
        onNodeWithContentDescription(string(CommonStrings.a11y_start_call))
            .assertTouchWidthIsEqualTo(48.dp)
            .assertTouchHeightIsEqualTo(48.dp)
    }

    @Test
    fun `an open menu closes when the right to call goes, and stays closed when it comes back`() = runAndroidComposeUiTest<ComponentActivity> {
        var canStartCall by mutableStateOf(true)
        setContent {
            ElementTheme { SpiralGroupCallButton(canStartCall = canStartCall, onStartCall = {}) }
        }
        onNodeWithContentDescription(string(CommonStrings.a11y_start_call)).performClick()
        onNodeWithText(string(CommonStrings.action_voice_call)).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
        canStartCall = false
        waitForIdle()
        assertMenuClosed()
        canStartCall = true
        waitForIdle()
        // No tap since: the menu must not pop open by itself
        assertMenuClosed()
    }

    @Test
    fun `TalkBack announces the button as a drop-down`() = runAndroidComposeUiTest<ComponentActivity> {
        setButton()
        onNodeWithContentDescription(string(CommonStrings.a11y_start_call))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setButton(
        canStartCall: Boolean = true,
        onStartCall: (Boolean) -> Unit = {},
    ) {
        setContent {
            ElementTheme { SpiralGroupCallButton(canStartCall = canStartCall, onStartCall = onStartCall) }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertMenuClosed() {
        onAllNodesWithText(string(CommonStrings.action_voice_call)).assertCountEquals(0)
        onAllNodesWithText(string(CommonStrings.action_video_call)).assertCountEquals(0)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int) = activity!!.getString(id)
}
