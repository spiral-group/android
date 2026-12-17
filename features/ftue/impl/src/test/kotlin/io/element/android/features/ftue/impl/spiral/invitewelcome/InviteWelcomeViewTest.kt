/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.ftue.impl.spiral.invitewelcome

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A12-4 commit 2: the welcome's page. */
class InviteWelcomeViewTest : RobolectricTest() {
    @Test
    fun `the inviter by name, both avatars as one label, Message and Later`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<InviteWelcomeEvent>()
        var later = 0
        setContent { InviteWelcomeView(anInviteWelcomeState(eventSink = { events += it }), onLater = { later++ }, onOpenChat = {}) }
        onNodeWithText("You're on Spiral together with Emma").assertExists()
        onNode(hasContentDescription("Emma and you")).assertExists()
        onNodeWithText("@emma:spiral.md", substring = true).assertDoesNotExist()
        onNodeWithText("Say hello to Emma").performClick()
        onNodeWithTag(TestTags.spiralInviteWelcomeMessage.value).performScrollTo().performClick()
        onNodeWithTag(TestTags.spiralInviteWelcomeLater.value).performScrollTo().performClick()
        assertThat(events).containsExactly(InviteWelcomeEvent.Message, InviteWelcomeEvent.Message)
        assertThat(later).isEqualTo(1)
    }

    @Test
    fun `while the chat opens both buttons wait, and Back does nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        var later = 0
        setContent { InviteWelcomeView(anInviteWelcomeState(opening = AsyncAction.Loading), onLater = { later++ }, onOpenChat = {}) }
        onNodeWithTag(TestTags.spiralInviteWelcomeMessage.value).assertIsNotEnabled()
        onNodeWithTag(TestTags.spiralInviteWelcomeLater.value).assertIsNotEnabled()
        activity!!.runOnUiThread { activity!!.onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
        assertThat(later).isEqualTo(0)
        assertThat(activity!!.isFinishing).isFalse()
    }

    @Test
    fun `an opened chat is handed over once, a failure is said`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<RoomId>()
        setContent {
            InviteWelcomeView(
            anInviteWelcomeState(opening = AsyncAction.Success(RoomId("!r:spiral.md"))),
            onLater = {},
            onOpenChat = { opened += it }
        )
        }
        waitForIdle()
        assertThat(opened).containsExactly(RoomId("!r:spiral.md"))
    }

    @Test
    fun `a failure keeps the page and says so`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { InviteWelcomeView(anInviteWelcomeState(opening = AsyncAction.Failure(IllegalStateException())), onLater = {}, onOpenChat = {}) }
        onNodeWithText(activity!!.getString(CommonStrings.common_error)).assertExists()
        onNodeWithText("You're on Spiral together with Emma").assertExists()
    }
}
