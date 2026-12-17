/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.element.android.features.ftue.impl.sessionverification.choosemode.aChooseSelfVerificationModeState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "h1024dp")
class SpiralIdentityConfirmationRestorationTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the Sign out question closes when the activity is recreated, and nobody is signed out`() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            SpiralIdentityConfirmationView(
                state = aChooseSelfVerificationModeState(),
                onUseAnotherDevice = EnsureNeverCalled(),
                onUseRecoveryKey = EnsureNeverCalled(),
                onResetKey = EnsureNeverCalled(),
                onLearnMore = EnsureNeverCalled(),
                onSignOut = EnsureNeverCalled(),
            )
        }
        val title = rule.activity.getString(SpiralStrings.screen_identity_confirmation_sign_out_title_spiral)
        rule.onNodeWithText(rule.activity.getString(SpiralStrings.screen_identity_confirmation_sign_out_spiral)).performClick()
        rule.onAllNodesWithText(title).assertCountEquals(1)
        restoration.emulateSavedInstanceStateRestore()
        rule.onAllNodesWithText(title).assertCountEquals(0)
    }
}
