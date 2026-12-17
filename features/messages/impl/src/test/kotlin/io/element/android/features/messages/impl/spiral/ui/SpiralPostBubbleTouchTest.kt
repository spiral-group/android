/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * A post's bubble by keyboard (the bubble has no clickable, so no focus of a clickable's): Tab reaches it, Enter or Space is the row's tap,
 * Shift+F10 or the context-menu key opens the message's menu, and none of it adds a semantics node a screen reader would stop on.
 */
class SpiralPostBubbleTouchTest : RobolectricTest() {
    private val taps = mutableListOf<Unit>()
    private val menus = mutableListOf<Unit>()
    private var isBubbleFocused = false

    @Test
    fun `Tab reaches a post's bubble and Shift+F10 opens the message's menu`() = runAndroidComposeUiTest<ComponentActivity> {
        tabToBubble()
        onNodeWithTag(BEFORE).performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        assertThat(menus).hasSize(1)
        assertThat(taps).isEmpty()
    }

    @Test
    fun `the context-menu key opens the menu, Enter and Space are the row's tap`() = runAndroidComposeUiTest<ComponentActivity> {
        tabToBubble()
        onNodeWithTag(BEFORE).performKeyInput { pressKey(Key.Menu) }
        assertThat(menus).hasSize(1)
        onNodeWithTag(BEFORE).performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag(BEFORE).performKeyInput { pressKey(Key.Spacebar) }
        assertThat(taps).hasSize(2)
    }

    @Test
    fun `a key released on the bubble after its press went elsewhere does nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        // A key pressed while something else had the focus (an IME's «Next» that moves it onto the bubble), released on the bubble
        setBubble()
        onNodeWithTag(BEFORE).requestFocus()
        onNodeWithTag(BEFORE).performKeyInput {
            keyDown(Key.Enter)
            pressKey(Key.Tab)
            keyUp(Key.Enter)
        }
        assertThat(isBubbleFocused).isTrue()
        assertThat(taps).isEmpty()
        // A whole press on the bubble is its tap
        onNodeWithTag(BEFORE).performKeyInput { pressKey(Key.Enter) }
        assertThat(taps).hasSize(1)
    }

    @Test
    fun `the bubble's focus adds nothing a screen reader stops on`() = runAndroidComposeUiTest<ComponentActivity> {
        tabToBubble()
        onNodeWithTag(BUBBLE, useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.RequestFocus))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
    }

    private fun AndroidComposeUiTest<ComponentActivity>.tabToBubble() {
        setBubble()
        onNodeWithTag(BEFORE).requestFocus()
        assertThat(isBubbleFocused).isFalse()
        onNodeWithTag(BEFORE).performKeyInput { pressKey(Key.Tab) }
        // The bubble itself holds the keyboard's focus: without its focus target, Tab finds nothing to move to
        assertThat(isBubbleFocused).isTrue()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setBubble() {
        setContent {
            Column {
                Box(Modifier.testTag(BEFORE).size(40.dp).focusable())
                Box(
                    Modifier
                        .testTag(BUBBLE)
                        .size(200.dp)
                        .onFocusChanged { isBubbleFocused = it.hasFocus }
                        .spiralPostBubbleTouch(onClick = { taps += Unit }, onLongClick = { menus += Unit })
                )
            }
        }
    }

    private companion object {
        const val BEFORE = "before"
        const val BUBBLE = "bubble"
    }
}
