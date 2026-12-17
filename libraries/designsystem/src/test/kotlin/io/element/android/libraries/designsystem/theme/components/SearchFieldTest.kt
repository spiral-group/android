/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.theme.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * The search field as a screen reader meets it: while there is nothing to clear, the field is its only actionable node (the search
 * glyph is drawn, not offered as a button with no label and no action); with text and focus, Clear is a labelled button that works.
 * The glyph keeps the button's 48 dp slot, so the field is as tall as before.
 */
class SearchFieldTest : RobolectricTest() {
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test
    fun `an empty field offers no button, only itself`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementTheme { SearchField(state = TextFieldState(), placeholder = "Search for someone") } }

        assertThat(onAllNodes(isButton, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        assertThat(onAllNodes(hasClickAction() and !hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        assertThat(onNode(hasSetTextAction()).getBoundsInRoot().height).isEqualTo(48.dp)
    }

    @Test
    fun `a field with text but no focus offers no Clear`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementTheme { SearchField(state = TextFieldState("alice"), placeholder = "Search for someone") } }

        assertThat(onAllNodes(isButton, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun `a field with text and focus offers Clear, which clears it`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = TextFieldState("alice")
        setContent { ElementTheme { SearchField(state = state, placeholder = "Search for someone") } }

        onNode(hasSetTextAction()).requestFocus()
        onNodeWithContentDescription("Clear", useUnmergedTree = true).performClick()

        assertThat(state.text.toString()).isEmpty()
        assertThat(onAllNodes(isButton, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
    }
}
