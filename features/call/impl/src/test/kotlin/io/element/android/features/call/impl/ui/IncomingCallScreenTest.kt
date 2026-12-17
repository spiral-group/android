/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.call.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.notifications.aCallNotificationData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** The caller's line on an RTL screen: an ID (what a nameless caller is shown by) reads left to right, a name keeps its direction. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IncomingCallScreenTest : RobolectricTest() {
    @Test
    fun `a caller without a name is shown by the ID, left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        // The ringing notification's sender name is getDisambiguatedDisplayName: the ID when there is no name, never null
        setRtl(senderName = "@bob:server.org")
        assertThat(layoutOf("@bob:server.org").getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Ltr)
    }

    @Test
    fun `a caller's name keeps the screen's direction`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl(senderName = "باب")
        assertThat(layoutOf("باب").getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Rtl)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRtl(senderName: String) {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                IncomingCallScreen(notificationData = aCallNotificationData(senderName = senderName), onAnswer = {}, onCancel = {})
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }
}
