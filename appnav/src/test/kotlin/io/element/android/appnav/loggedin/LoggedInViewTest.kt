/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.appnav.loggedin

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.push.api.PusherRegistrationFailure
import io.element.android.libraries.pushproviders.api.PushTokenNotKnownException
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class LoggedInViewTest : RobolectricTest() {
    // Seen on the staging walks, 2026-12-24, right after signing in on a bad network
    @Test
    fun `a push registration the network failed, the first one too, or whose token isn't there yet is no window`() {
        val lost = ClientException.Generic("error sending request for url (https://matrix.spiral.test/_matrix/client/v3/pushers/set)", null)
        assertWindows(
            PusherRegistrationFailure.RegistrationFailure(lost, isRegisteringAgain = false) to null,
            PusherRegistrationFailure.RegistrationFailure(lost, isRegisteringAgain = true) to null,
            PushTokenNotKnownException("Unable to register pusher, Firebase token is not known.") to null,
        )
    }

    // It doesn't mend itself: without the window nobody would know why no notification comes
    @Test
    fun `a push registration the server refused is told, the first one and a later one, as is any other failure`() {
        val refused = ClientException.MatrixApi(ErrorKind.Forbidden, "M_FORBIDDEN", "Pushers are off here", null)
        assertWindows(
            PusherRegistrationFailure.RegistrationFailure(refused, isRegisteringAgain = false) to "Pushers are off here",
            PusherRegistrationFailure.RegistrationFailure(refused, isRegisteringAgain = true) to "Pushers are off here",
            IllegalStateException("broken") to "Other error: broken",
            PusherRegistrationFailure.NoDistributorsAvailable() to "No distributors available",
            PusherRegistrationFailure.NoProvidersAvailable() to "No providers available",
        )
    }

    /** Each failure with the reason its window gives, or null for no window. */
    private fun assertWindows(vararg failures: Pair<Throwable, String?>) = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aLoggedInState())
        setContent { LoggedInView(state = state, navigateToNotificationTroubleshoot = EnsureNeverCalled()) }
        for ((failure, reason) in failures) {
            state = aLoggedInState(pusherRegistrationState = AsyncData.Failure(failure))
            waitForIdle()
            onAllNodes(isDialog()).assertCountEquals(if (reason == null) 0 else 1)
            if (reason != null) onNodeWithText(reason, substring = true).assertIsDisplayed()
        }
    }
}
