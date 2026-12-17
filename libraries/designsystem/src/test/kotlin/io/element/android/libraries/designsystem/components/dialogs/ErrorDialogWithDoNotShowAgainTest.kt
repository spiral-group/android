/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.components.dialogs

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The push error's «Do not show this again» is one checkbox with its words, as TalkBack reads it, and the words tick it. */
class ErrorDialogWithDoNotShowAgainTest : RobolectricTest() {
    private val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

    @Test
    fun `the checkbox is named by its words`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ErrorDialogWithDoNotShowAgain(content = "Content", onDismiss = {}) }
        val words = activity!!.getString(CommonStrings.common_do_not_show_this_again)
        onNode(checkbox).assert(hasText(words))
    }

    @Test
    fun `tapping the words ticks the box`() = runAndroidComposeUiTest<ComponentActivity> {
        var dismissedWith: Boolean? = null
        setContent { ErrorDialogWithDoNotShowAgain(content = "Content", onDismiss = { dismissedWith = it }) }
        onNodeWithText(activity!!.getString(CommonStrings.common_do_not_show_this_again), useUnmergedTree = true).performClick()
        onNode(checkbox).assertIsOn()
        onNodeWithText(activity!!.getString(CommonStrings.action_ok)).performClick()
        assertThat(dismissedWith).isTrue()
    }
}
