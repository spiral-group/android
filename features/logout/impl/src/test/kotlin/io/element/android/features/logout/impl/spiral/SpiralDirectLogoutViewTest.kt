/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.logout.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.logout.api.direct.DirectLogoutEvent
import io.element.android.features.logout.api.direct.aDirectLogoutState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.spiral.SignOutUnreachableException
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralDirectLogoutViewTest : RobolectricTest() {
    @Test
    fun `the server can't be reached - Sign out anyway leaves without it`() = runAndroidComposeUiTest {
        val events = show(SignOutUnreachableException())
        onNodeWithText(activity!!.getString(SpiralStrings.screen_signout_server_unreachable_content_spiral)).assertExists()
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)
        events.assertSingle(DirectLogoutEvent.Logout(ignoreSdkError = true, skipConfirmation = false))
    }

    @Test
    fun `the server can't be reached - Cancel stays`() = runAndroidComposeUiTest {
        val events = show(SignOutUnreachableException())
        clickOn(CommonStrings.action_cancel, inDialog = true)
        events.assertSingle(DirectLogoutEvent.CloseDialogs)
    }

    @Test
    fun `the server refused - Element's words`() = runAndroidComposeUiTest {
        val events = show(Exception("no"))
        onNodeWithText(activity!!.getString(CommonStrings.error_unknown)).assertExists()
        clickOn(CommonStrings.action_signout_anyway, inDialog = true)
        events.assertSingle(DirectLogoutEvent.Logout(ignoreSdkError = true, skipConfirmation = false))
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(failure: Exception): EventsRecorder<DirectLogoutEvent> {
        val events = EventsRecorder<DirectLogoutEvent>()
        setContent { SpiralDirectLogoutView().Render(aDirectLogoutState(logoutAction = AsyncAction.Failure(failure), eventSink = events)) }
        return events
    }
}
