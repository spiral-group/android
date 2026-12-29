/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.signedout.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.signedout.impl.SignedOutEvent
import io.element.android.features.signedout.impl.SignedOutState
import io.element.android.features.signedout.impl.aSignedOutState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.pressBackKey
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** 1.0.5 (iOS Q9): Spiral's notice of the server's sign-out keeps the account it names, and OK or Back is the one way on. */
class SpiralSignedOutViewTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "h1024dp")
    fun `the signed out account is named`() = runAndroidComposeUiTest {
        setView(aSignedOutState(signedOutSession = aMatrixUser(id = "@alice:server.org", displayName = "Alice"), eventSink = EventsRecorder(false)))
        onNodeWithText("Alice").assertIsDisplayed()
        onNodeWithText("@alice:server.org").assertIsDisplayed()
    }

    @Test
    fun `OK sends Submit, which removes the session`() = runAndroidComposeUiTest {
        val events = EventsRecorder<SignedOutEvent>()
        setView(aSignedOutState(eventSink = events))
        clickOn(CommonStrings.action_ok)
        events.assertSingle(SignedOutEvent.Submit)
    }

    @Test
    fun `Back is OK, so nothing behind the notice is reached`() = runAndroidComposeUiTest {
        val events = EventsRecorder<SignedOutEvent>()
        setView(aSignedOutState(eventSink = events))
        pressBackKey()
        events.assertSingle(SignedOutEvent.Submit)
    }

    @Test
    fun `while the session is removed, OK can't be pressed again`() = runAndroidComposeUiTest {
        setView(aSignedOutState(submitAction = AsyncAction.Loading, eventSink = EventsRecorder(false)))
        onNode(hasClickAction()).assertIsNotEnabled()
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setView(state: SignedOutState) {
    setContent { SpiralSignedOutView(state = state) }
}
