/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.spiralrules.account.SignInMethods
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SecurityViewTest : RobolectricTest() {
    /** A Google-only account adds a phrase: the dialog names no provider, as the page's own words don't (google-sign-in § 7). */
    @Test
    fun `the Add phrase dialog of an account without Apple names no provider`() = runAndroidComposeUiTest<ComponentActivity> {
        val googleOnly = SignInMethods(phrase = false, apple = false, isAppleAvailable = true, google = true, isGoogleAvailable = true)
        setContent {
            SecurityView(
                state = aSecurityState(methods = googleOnly, confirming = IdentityFlow.AddPhrase),
                onBackClick = {},
                onOpenDevices = {},
                onOpenEncryption = {},
                onOpenScreenLock = {},
            )
        }
        onNodeWithText(
            "You will choose 12 words. They open your account on any device, alongside your other ways in. " +
                "You stay signed in on this device, and your messages are not affected."
        ).assertExists()
        onNodeWithText("alongside Sign in with Apple", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an account without a phrase reads the footer that names its ways in`() = runAndroidComposeUiTest<ComponentActivity> {
        setSecurityView(aSecurityState(methods = noPhrase))
        onAllNodesWithText(NO_PHRASE_FOOTER, substring = true).assertCountEquals(1)
        onAllNodesWithText(PHRASE_FOOTER, substring = true).assertCountEquals(0)
    }

    @Test
    fun `an account with a phrase reads today's footer`() = runAndroidComposeUiTest<ComponentActivity> {
        setSecurityView(aSecurityState(methods = withPhrase))
        onAllNodesWithText(PHRASE_FOOTER, substring = true).assertCountEquals(1)
        onAllNodesWithText(NO_PHRASE_FOOTER, substring = true).assertCountEquals(0)
    }

    /** Unknown is the state while loading and after a failed read alike (the store keeps it on a failure). */
    @Test
    fun `an unknown account reads today's footer`() = runAndroidComposeUiTest<ComponentActivity> {
        setSecurityView(aSecurityState(methods = SignInMethods.Unknown))
        onAllNodesWithText(PHRASE_FOOTER, substring = true).assertCountEquals(1)
        onAllNodesWithText(NO_PHRASE_FOOTER, substring = true).assertCountEquals(0)
    }

    private fun ComposeUiTest.setSecurityView(state: SecurityState) {
        setContent {
            SecurityView(state = state, onBackClick = {}, onOpenDevices = {}, onOpenEncryption = {}, onOpenScreenLock = {})
        }
    }

    private companion object {
        val noPhrase = SignInMethods(phrase = false, apple = true, isAppleAvailable = true, google = false, isGoogleAvailable = true)
        val withPhrase = SignInMethods(phrase = true, apple = false, isAppleAvailable = true, google = false, isGoogleAvailable = true)
        const val PHRASE_FOOTER = "Your sign-in phrase opens your account on a new device."
        const val NO_PHRASE_FOOTER = "Your ways in open your account on a new device."
    }
}
