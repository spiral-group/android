/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.impl.sessionverification.choosemode.ChooseSelfVerificationModePresenter
import io.element.android.features.ftue.impl.sessionverification.choosemode.aChooseSelfVerificationModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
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

    // Back from the key's page, over which the network went
    @Test
    fun `the choices seen before a page over this one are there without a network, with no placeholder first`() {
        val encryptionService = FakeEncryptionService().apply {
            recoveryStateStateFlow.value = RecoveryState.INCOMPLETE
            hasDevicesToVerifyAgainst.value = AsyncData.Success(false)
        }
        val presenter = ChooseSelfVerificationModePresenter(FakeMatrixClient(), encryptionService)
        var isOnTop by mutableStateOf(true)
        val seen = mutableListOf<Boolean?>()
        rule.setContent {
            // As the back stack keeps a page under another one
            val holder = rememberSaveableStateHolder()
            if (isOnTop) {
                holder.SaveableStateProvider("the choices") { seen += presenter.present().buttonsState.dataOrNull()?.canUseRecoveryKey }
            }
        }
        rule.waitForIdle()
        assertThat(seen.last()).isTrue()
        isOnTop = false
        encryptionService.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
        rule.waitForIdle()
        seen.clear()
        isOnTop = true
        rule.waitForIdle()
        assertThat(seen).isNotEmpty()
        assertThat(seen.distinct()).containsExactly(true)
    }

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
