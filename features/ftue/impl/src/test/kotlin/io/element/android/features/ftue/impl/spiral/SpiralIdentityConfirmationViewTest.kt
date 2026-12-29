/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.ftue.impl.spiral

import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.impl.sessionverification.choosemode.ChooseSelfVerificationModeState
import io.element.android.features.ftue.impl.sessionverification.choosemode.aButtonsState
import io.element.android.features.ftue.impl.sessionverification.choosemode.aChooseSelfVerificationModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.assertNodeWithTextIsDisplayed
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@Config(qualifiers = "h1024dp")
class SpiralIdentityConfirmationViewTest : RobolectricTest() {
    @Test
    fun `Confirm on another device goes to upstream's route`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(both(), onUseAnotherDevice = callback)
            clickOn(SpiralStrings.screen_identity_confirmation_use_another_device_spiral)
        }
    }

    @Test
    fun `Enter recovery key goes to upstream's route`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(both(), onUseRecoveryKey = callback)
            clickOn(SpiralStrings.screen_identity_confirmation_use_recovery_key_spiral)
        }
    }

    @Test
    fun `the link resets, with methods and without`() {
        for (state in listOf(both(), methods(device = false, recovery = false))) {
            runAndroidComposeUiTest<ComponentActivity> {
                ensureCalledOnce { callback ->
                    setView(state, onResetKey = callback)
                    clickOn(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral)
                }
            }
        }
    }

    @Test
    fun `Learn more opens the help`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(both(), onLearnMore = callback)
            clickOn(CommonStrings.action_learn_more)
        }
    }

    @Test
    fun `a key that failed after Back is said in the words of its own page, over the choices`() = runAndroidComposeUiTest {
        val cases = listOf(
            RecoveryKeyException.KeyRefused() to
                (SpiralStrings.screen_recovery_key_confirm_error_title_spiral to SpiralStrings.screen_recovery_key_confirm_error_content_spiral),
            RecoveryKeyException.NotDone() to (CommonStrings.common_something_went_wrong to SpiralStrings.screen_recovery_key_unknown_description_spiral),
        )
        var said = 0
        var state by mutableStateOf(both())
        setContent { View(state) }
        for ((failure, words) in cases) {
            state = both().copy(recoveryFailure = failure, onRecoveryFailureSaid = { said++ })
            waitForIdle()
            assertNodeWithTextIsDisplayed(words.first)
            assertNodeWithTextIsDisplayed(words.second)
            assertRows(device = true, recovery = true)
        }
        clickOn(CommonStrings.action_ok)
        assertThat(said).isEqualTo(1)
    }

    @Test
    fun `only the methods the account has are rows, none disabled`() = runAndroidComposeUiTest {
        var state by mutableStateOf(methods(device = false, recovery = true))
        setContent { View(state) }
        assertRows(device = false, recovery = true)
        state = methods(device = true, recovery = false)
        waitForIdle()
        assertRows(device = true, recovery = false)
        state = both()
        waitForIdle()
        assertRows(device = true, recovery = true)
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_subtitle_spiral)
    }

    // 1.0.5 (iOS Q9 «Завжди», `a81f3160eb`): Element's account card under the header, with one account on the phone too
    @Test
    fun `the account being confirmed is named under the header, while its methods are read and after`() {
        val alice = aMatrixUser(id = "@alice:spiral.md", displayName = "Alice Liddell")
        for (buttons in listOf(AsyncData.Loading(), AsyncData.Success(aButtonsState()))) {
            runAndroidComposeUiTest<ComponentActivity> {
                setView(aChooseSelfVerificationModeState(buttonsState = buttons, currentUser = alice))
                onNodeWithText("Alice Liddell").assertIsDisplayed()
                onNodeWithText("@alice:spiral.md").assertIsDisplayed()
            }
        }
    }

    @Test
    fun `no method, no card, the sentence says nothing is below, only the link`() = runAndroidComposeUiTest {
        setView(methods(device = false, recovery = false))
        assertRows(device = false, recovery = false)
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_subtitle_no_methods_spiral)
        onAllNodesWithText(text(SpiralStrings.screen_identity_confirmation_subtitle_spiral)).assertCountEquals(0)
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral)
    }

    @Test
    fun `while the methods are read, one Loading for a screen reader, nothing to tap but Sign out and Learn more`() = runAndroidComposeUiTest {
        setView(aChooseSelfVerificationModeState(buttonsState = AsyncData.Loading()))
        onAllNodesWithContentDescription(text(CommonStrings.common_loading)).assertCountEquals(1)
        for (row in methodTexts()) {
            onAllNodesWithText(row).assertCountEquals(0)
        }
        onAllNodesWithText(text(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral)).assertCountEquals(0)
        // The sentence of a page with methods: they are not known to be none
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_subtitle_spiral)
    }

    @Test
    fun `the placeholders are as high as both rows and the link, at 100 and 200 percent`() {
        for (fontScale in listOf(1f, 2f)) {
            runAndroidComposeUiTest<ComponentActivity> {
                var state by mutableStateOf(aChooseSelfVerificationModeState(buttonsState = AsyncData.Loading()))
                setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { View(state) }
                }
                val loading = onNodeWithTag(IDENTITY_METHODS_TAG, useUnmergedTree = true).getBoundsInRoot()
                state = both()
                waitForIdle()
                val known = onNodeWithTag(IDENTITY_METHODS_TAG, useUnmergedTree = true).getBoundsInRoot()
                assertThat(loading.bottom - loading.top).isEqualTo(known.bottom - known.top)
                assertThat(loading.top).isEqualTo(known.top)
            }
        }
    }

    @Test
    fun `while a given key does its work only its row is busy, and it stays as high`() {
        for (fontScale in listOf(1f, 2f)) {
            runAndroidComposeUiTest<ComponentActivity> {
                val taps = mutableListOf<String>()
                var state by mutableStateOf(both())
                setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        View(state, onUseAnotherDevice = { taps += "device" }, onUseRecoveryKey = { taps += "key" }, onResetKey = { taps += "reset" })
                    }
                }
                val before = onNodeWithTag(IDENTITY_METHODS_TAG, useUnmergedTree = true).getBoundsInRoot()
                state = aChooseSelfVerificationModeState(buttonsState = AsyncData.Success(aButtonsState(isUsingRecoveryKey = true)))
                waitForIdle()
                assertThat(onNodeWithTag(IDENTITY_METHODS_TAG, useUnmergedTree = true).getBoundsInRoot()).isEqualTo(before)
                val (device, key) = methodTexts()
                // One element to a screen reader: the row's words, «Loading…», and that it can't be used now
                onNodeWithText(key).assertIsNotEnabled().assertContentDescriptionEquals(text(CommonStrings.common_loading)).performClick()
                onNodeWithText(device).assertIsEnabled().performClick()
                onNodeWithText(text(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral)).assertIsEnabled().performClick()
                assertThat(taps).containsExactly("device", "reset").inOrder()
            }
        }
    }

    @Test
    fun `Sign out asks first and Cancel keeps the person signed in`() = runAndroidComposeUiTest {
        setView(both(), onSignOut = EnsureNeverCalled())
        clickOn(SpiralStrings.screen_identity_confirmation_sign_out_spiral)
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_sign_out_title_spiral)
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_sign_out_content_spiral)
        clickOn(CommonStrings.action_cancel)
        onAllNodesWithText(text(SpiralStrings.screen_identity_confirmation_sign_out_title_spiral)).assertCountEquals(0)
    }

    @Test
    fun `Sign out asks first and its button signs out once`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(both(), onSignOut = callback)
            clickOn(SpiralStrings.screen_identity_confirmation_sign_out_spiral)
            // The app bar's button and the dialog's say the same: the dialog's is the one under the title
            val submit = onAllNodesWithText(text(SpiralStrings.screen_identity_confirmation_sign_out_submit_spiral))
            submit.assertCountEquals(2)
            submit[1].performClick()
            waitForIdle()
            onAllNodesWithText(text(SpiralStrings.screen_identity_confirmation_sign_out_title_spiral)).assertCountEquals(0)
        }
    }

    @Test
    fun `Back leaves the app, as upstream's page`() = runAndroidComposeUiTest<ComponentActivity> {
        setView(both())
        activity!!.onBackPressedDispatcher.onBackPressed()
        waitForIdle()
        assertThat(activity!!.isFinishing).isTrue()
    }

    @Test
    fun `a tap on the placeholders reaches no method`() = runAndroidComposeUiTest {
        setView(aChooseSelfVerificationModeState(buttonsState = AsyncData.Loading()))
        onNodeWithTag(IDENTITY_METHODS_TAG, useUnmergedTree = true).performTouchInput {
            // Where each row and the link will be: the card's two halves and the bottom
            click(Offset(centerX, height * 0.15f))
            click(center)
            click(Offset(centerX, height * 0.55f))
            click(Offset(centerX, height - 2f))
        }
        waitForIdle()
    }

    @Test
    fun `a read that failed or never started draws the placeholders, as upstream`() {
        for (buttons in listOf(AsyncData.Uninitialized, AsyncData.Failure(IllegalStateException("read")))) {
            runAndroidComposeUiTest<ComponentActivity> {
                setView(aChooseSelfVerificationModeState(buttonsState = buttons))
                onAllNodesWithContentDescription(text(CommonStrings.common_loading)).assertCountEquals(1)
                for (row in methodTexts() + text(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral)) {
                    onAllNodesWithText(row).assertCountEquals(0)
                }
            }
        }
    }

    @Test
    fun `the placeholders are seen only after the delay`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        var isPast: Boolean? = null
        setContent { isPast = isPastPlaceholderDelay() }
        mainClock.advanceTimeBy(PLACEHOLDER_DELAY.inWholeMilliseconds - 20)
        assertThat(isPast).isFalse()
        mainClock.advanceTimeBy(40)
        assertThat(isPast).isTrue()
    }

    @Test
    fun `the shimmer moves, and stands still at full under TalkBack`() {
        for (talkBack in listOf(false, true)) {
            runAndroidComposeUiTest<ComponentActivity> {
                shadowOf(activity!!.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(talkBack)
                mainClock.autoAdvance = false
                val seen = mutableSetOf<Float>()
                setContent { seen += shimmerAlpha().value }
                repeat(10) { mainClock.advanceTimeBy(100) }
                if (talkBack) assertThat(seen).containsExactly(1f) else assertThat(seen.size).isGreaterThan(2)
            }
        }
    }

    @Test
    fun `with the system's animations off the placeholders stand still at full, not half seen`() = runAndroidComposeUiTest<ComponentActivity> {
        val resolver = activity!!.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            mainClock.autoAdvance = false
            val seen = mutableSetOf<Float>()
            setContent { seen += shimmerAlpha().value }
            repeat(10) { mainClock.advanceTimeBy(100) }
            assertThat(seen).containsExactly(1f)
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(res: Int) = activity!!.getString(res)

    private fun AndroidComposeUiTest<ComponentActivity>.methodTexts() = listOf(
        text(SpiralStrings.screen_identity_confirmation_use_another_device_spiral),
        text(SpiralStrings.screen_identity_confirmation_use_recovery_key_spiral),
    )

    private fun AndroidComposeUiTest<ComponentActivity>.assertRows(device: Boolean, recovery: Boolean) {
        val (deviceText, recoveryText) = methodTexts()
        onAllNodesWithText(deviceText).assertCountEquals(if (device) 1 else 0)
        onAllNodesWithText(recoveryText).assertCountEquals(if (recovery) 1 else 0)
        // A row that is shown can be tapped: upstream drew the missing ones disabled
        if (device) onAllNodesWithText(deviceText)[0].assert(hasClickAction())
        if (recovery) onAllNodesWithText(recoveryText)[0].assert(hasClickAction())
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setView(
        state: ChooseSelfVerificationModeState,
        onUseAnotherDevice: () -> Unit = EnsureNeverCalled(),
        onUseRecoveryKey: () -> Unit = EnsureNeverCalled(),
        onResetKey: () -> Unit = EnsureNeverCalled(),
        onLearnMore: () -> Unit = EnsureNeverCalled(),
        onSignOut: () -> Unit = EnsureNeverCalled(),
    ) {
        setContent { View(state, onUseAnotherDevice, onUseRecoveryKey, onResetKey, onLearnMore, onSignOut) }
    }

    @Composable
    private fun View(
        state: ChooseSelfVerificationModeState,
        onUseAnotherDevice: () -> Unit = EnsureNeverCalled(),
        onUseRecoveryKey: () -> Unit = EnsureNeverCalled(),
        onResetKey: () -> Unit = EnsureNeverCalled(),
        onLearnMore: () -> Unit = EnsureNeverCalled(),
        onSignOut: () -> Unit = EnsureNeverCalled(),
    ) = SpiralIdentityConfirmationView(
        state = state,
        onUseAnotherDevice = onUseAnotherDevice,
        onUseRecoveryKey = onUseRecoveryKey,
        onResetKey = onResetKey,
        onLearnMore = onLearnMore,
        onSignOut = onSignOut,
    )

    private fun both() = methods(device = true, recovery = true)

    private fun methods(device: Boolean, recovery: Boolean) = aChooseSelfVerificationModeState(
        buttonsState = AsyncData.Success(aButtonsState(canUseAnotherDevice = device, canUseRecoveryKey = recovery)),
    )
}
