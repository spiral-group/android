/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.posts

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

/** W9 § 4.8: the screen under an open post is out of a screen reader's and a keyboard's reach, and back when it closes. */
class UnderPostViewerTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `while a post is open the room's nodes are gone for a screen reader and Tab, and back after`() = with(rule) {
        var isOpen by mutableStateOf(true)
        var focusManager: FocusManager? = null
        var isComposerFocused = false
        setContent {
            focusManager = LocalFocusManager.current
            Column(Modifier.underPostViewer(isOpen)) {
                Text("The room")
                TextField(value = "", onValueChange = {}, modifier = Modifier.onFocusChanged { isComposerFocused = it.isFocused })
            }
        }
        onNode(hasText("The room")).assertDoesNotExist()
        runOnIdle { focusManager!!.moveFocus(FocusDirection.Next) }
        runOnIdle { assertThat(isComposerFocused).isFalse() }
        isOpen = false
        onNode(hasText("The room")).assertExists()
        Unit
    }
}
