/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.call.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.notifications.aCallNotificationData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** The incoming screen's order (W7 § 9, iOS and the board): Decline at the start, Accept at the end, mirrored in RTL. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralIncomingCallScreenTest : RobolectricTest() {
    @Test
    fun `Decline is at the start, Accept at the end`() = runAndroidComposeUiTest<ComponentActivity> {
        show(LayoutDirection.Ltr)
        assertThat(left("Decline")).isLessThan(left("Accept"))
    }

    @Test
    fun `in a right-to-left language the start is the right`() = runAndroidComposeUiTest<ComponentActivity> {
        show(LayoutDirection.Rtl)
        assertThat(left("Decline")).isGreaterThan(left("Accept"))
    }

    @Test
    fun `each button does what it says`() = runAndroidComposeUiTest<ComponentActivity> {
        var answered = 0
        var declined = 0
        setContent { SpiralIncomingCallScreen(aCallNotificationData(), onAnswer = { answered++ }, onCancel = { declined++ }) }
        onNodeWithContentDescription("Accept").performClick()
        onNodeWithContentDescription("Decline").performClick()
        assertThat(answered to declined).isEqualTo(1 to 1)
    }

    // Hardening 6b: an answer opens the call's session first, which can wait up to 5 s for the room's members on a bad network; the
    // screen meanwhile only greyed its buttons out and still said the caller was calling
    @Test
    fun `while the answer is under way, the line that said the caller is calling says the call is connecting`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var isAnswering by mutableStateOf(false)
            setContent { SpiralIncomingCallScreen(aCallNotificationData(), onAnswer = {}, onCancel = {}, isAnswering = isAnswering) }
            val line = onNodeWithText("is calling…").getBoundsInRoot()
            isAnswering = true
            onNodeWithText("is calling…").assertDoesNotExist()
            // In its place, the same size: nothing on the screen moves
            val connecting = onNodeWithText("Connecting…").getBoundsInRoot()
            assertThat(connecting.top).isEqualTo(line.top)
            assertThat(connecting.bottom).isEqualTo(line.bottom)
        }

    private fun AndroidComposeUiTest<ComponentActivity>.show(direction: LayoutDirection) = setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            SpiralIncomingCallScreen(aCallNotificationData(), onAnswer = {}, onCancel = {})
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.left(description: String) = onNodeWithContentDescription(description).getBoundsInRoot().left
}
