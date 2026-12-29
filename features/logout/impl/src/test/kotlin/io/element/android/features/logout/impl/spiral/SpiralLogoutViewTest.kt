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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.logout.impl.LogoutConfirmation
import io.element.android.features.logout.impl.LogoutEvent
import io.element.android.features.logout.impl.LogoutState
import io.element.android.features.logout.impl.R
import io.element.android.features.logout.impl.aLogoutState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.spiral.SignOutUnreachableException
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralLogoutViewTest : RobolectricTest() {
    @Test
    fun `another verified device - one question, and Sign out signs out`() = runAndroidComposeUiTest {
        val events = EventsRecorder<LogoutEvent>()
        setView(aLogoutState(confirmation = LogoutConfirmation.OtherVerifiedDevice, eventSink = events))

        onNodeWithText(text(SpiralStrings.screen_signout_confirmation_dialog_title_spiral)).assertExists()
        onNodeWithText(text(SpiralStrings.screen_signout_confirmation_dialog_content_spiral)).assertExists()
        onNodeWithText(text(CommonStrings.action_remove)).assertDoesNotExist()
        clickOn(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral, inDialog = true)

        events.assertSingle(LogoutEvent.Logout(ignoreSdkError = false))
    }

    @Test
    fun `another verified device - Cancel leaves`() = runAndroidComposeUiTest {
        ensureCalledOnce { onDismiss ->
            setView(
                aLogoutState(confirmation = LogoutConfirmation.OtherVerifiedDevice, eventSink = EventsRecorder(expectEvents = false)),
                onDismiss = onDismiss,
            )
            clickOn(CommonStrings.action_cancel, inDialog = true)
        }
    }

    @Test
    fun `the last device without recovery - says what is at stake, Sign out signs out`() = runAndroidComposeUiTest {
        val events = EventsRecorder<LogoutEvent>()
        setView(aLogoutState(confirmation = LogoutConfirmation.NoRecovery, eventSink = events))

        onNodeWithText(text(R.string.screen_signout_recovery_disabled_title)).assertExists()
        // Not upstream's sheet that offers to make a key here
        onNodeWithText(text(R.string.screen_chat_backup_recovery_action_setup)).assertDoesNotExist()
        clickOn(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral, inDialog = true)

        events.assertSingle(LogoutEvent.Logout(ignoreSdkError = false))
    }

    @Test
    fun `the last device without recovery - Settings opens the chat backup`() = runAndroidComposeUiTest {
        ensureCalledOnce { onOpenSettings ->
            setView(
                aLogoutState(confirmation = LogoutConfirmation.NoRecovery, eventSink = EventsRecorder(expectEvents = false)),
                onOpenSettingsClick = onOpenSettings,
            )
            clickOn(CommonStrings.common_settings, inDialog = true)
        }
    }

    @Test
    fun `the last device without a key backup - says what is at stake, with Sign out and Settings`() = runAndroidComposeUiTest {
        val events = EventsRecorder<LogoutEvent>()
        setView(aLogoutState(confirmation = LogoutConfirmation.KeyBackupDisabled, eventSink = events))

        onNodeWithText(text(R.string.screen_signout_key_backup_disabled_subtitle)).assertExists()
        onNodeWithText(text(CommonStrings.common_settings)).assertExists()
        clickOn(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral, inDialog = true)

        events.assertSingle(LogoutEvent.Logout(ignoreSdkError = false))
    }

    @Test
    fun `the last device with a recovery key - upstream's page to check it`() = runAndroidComposeUiTest {
        setView(aLogoutState(confirmation = LogoutConfirmation.RecoveryKeyOnly, eventSink = EventsRecorder(expectEvents = false)))

        onNodeWithText(text(R.string.screen_signout_save_recovery_key_action_check)).assertExists()
    }

    @Test
    fun `the server can't be reached - says so, and Sign out anyway leaves without it`() = runAndroidComposeUiTest {
        val events = EventsRecorder<LogoutEvent>()
        setView(aLogoutState(logoutAction = AsyncAction.Failure(SignOutUnreachableException()), eventSink = events))

        onNodeWithText(text(SpiralStrings.screen_signout_server_unreachable_title_spiral)).assertExists()
        onNodeWithText(text(SpiralStrings.screen_signout_server_unreachable_content_spiral)).assertExists()
        onNodeWithText(text(CommonStrings.error_unknown)).assertDoesNotExist()
        clickOn(SpiralStrings.screen_signout_server_unreachable_submit_spiral, inDialog = true)

        events.assertSingle(LogoutEvent.Logout(ignoreSdkError = true))
    }

    @Test
    fun `the server can't be reached - Cancel leaves the sign-out, not the account`() = runAndroidComposeUiTest {
        ensureCalledOnce { onDismiss ->
            setView(
                aLogoutState(logoutAction = AsyncAction.Failure(SignOutUnreachableException()), eventSink = EventsRecorder(expectEvents = false)),
                onDismiss = onDismiss,
            )
            clickOn(CommonStrings.action_cancel, inDialog = true)
        }
    }

    @Test
    fun `the server refused - Element's words, as it was reached`() = runAndroidComposeUiTest {
        setView(aLogoutState(logoutAction = AsyncAction.Failure(Exception("no")), eventSink = EventsRecorder(expectEvents = false)))

        onNodeWithText(text(CommonStrings.error_unknown)).assertExists()
        onNodeWithText(text(SpiralStrings.screen_signout_server_unreachable_title_spiral)).assertDoesNotExist()
    }

    @Test
    fun `not known yet - nothing for a moment, then the question's shape with Sign out off`() = runAndroidComposeUiTest {
        mainClock.autoAdvance = false
        setView(aLogoutState(confirmation = LogoutConfirmation.Loading, eventSink = EventsRecorder(expectEvents = false)))
        mainClock.advanceTimeBy(100)
        onNodeWithTag(TestTags.spiralSignOutLoading.value).assertDoesNotExist()

        mainClock.advanceTimeBy(300)

        onNodeWithTag(TestTags.spiralSignOutLoading.value, useUnmergedTree = true).assertExists()
        onNode(hasText(text(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral)) and hasAnyAncestor(isDialog())).assertIsNotEnabled()
    }

    @Test
    fun `the server answers and the app still can't tell - says it couldn't, and OK leaves`() = runAndroidComposeUiTest {
        ensureCalledOnce { onDismiss ->
            setView(
                aLogoutState(confirmation = LogoutConfirmation.Loading, eventSink = EventsRecorder(expectEvents = false)),
                onDismiss = onDismiss,
                unknown = SignOutWait.Failed,
            )
            onNodeWithText(text(CommonStrings.error_unknown)).assertExists()
            clickOn(CommonStrings.action_ok, inDialog = true)
        }
    }

    @Test
    fun `the server can't be reached while the devices are known - without the sentence about the only one`() = runAndroidComposeUiTest {
        setView(aLogoutState(logoutAction = AsyncAction.Failure(SignOutUnreachableException()), eventSink = EventsRecorder(expectEvents = false)))

        onNodeWithText(text(SpiralStrings.screen_signout_server_unreachable_content_spiral)).assertExists()
        onNodeWithText(text(SpiralStrings.screen_signout_server_unreachable_only_device_spiral), substring = true).assertDoesNotExist()
    }

    @Test
    fun `a refused sign-out - upstream's retry, which signs out without the server`() = runAndroidComposeUiTest {
        val events = EventsRecorder<LogoutEvent>()
        setView(aLogoutState(logoutAction = AsyncAction.Failure(IllegalStateException("refused")), eventSink = events))

        clickOn(CommonStrings.action_signout_anyway, inDialog = true)

        events.assertSingle(LogoutEvent.Logout(ignoreSdkError = true))
    }

    @Test
    fun `signed out - no question flashes while the screens go`() = runAndroidComposeUiTest {
        setView(
            aLogoutState(
                confirmation = LogoutConfirmation.NoRecovery,
                logoutAction = AsyncAction.Success(Unit),
                eventSink = EventsRecorder(expectEvents = false)
            )
        )

        onNodeWithText(text(R.string.screen_signout_recovery_disabled_title)).assertDoesNotExist()
        onNodeWithText(text(R.string.screen_signout_in_progress_dialog_content)).assertExists()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(res: Int) = activity!!.getString(res)

    private fun AndroidComposeUiTest<ComponentActivity>.setView(
        state: LogoutState,
        onDismiss: () -> Unit = EnsureNeverCalled(),
        onOpenSettingsClick: () -> Unit = EnsureNeverCalled(),
        unknown: SignOutWait = SignOutWait.Confirmation,
    ) {
        setContent {
            SpiralLogoutView(
                state = state,
                onDismiss = onDismiss,
                onGenerateRecoveryKeyClick = EnsureNeverCalledWithParam(),
                onCheckRecoveryKeyClick = EnsureNeverCalled(),
                onOpenSettingsClick = onOpenSettingsClick,
                onLearnMoreClick = EnsureNeverCalled(),
                unknown = SignOutWaitState(unknown, onSignOutAnyway = EnsureNeverCalled(), onSignOutWarned = EnsureNeverCalled()),
            )
        }
    }
}
