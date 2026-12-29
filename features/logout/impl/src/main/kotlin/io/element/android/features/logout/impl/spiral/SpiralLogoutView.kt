/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.impl.spiral

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.features.logout.impl.LogoutConfirmation
import io.element.android.features.logout.impl.LogoutEvent
import io.element.android.features.logout.impl.LogoutState
import io.element.android.features.logout.impl.LogoutStatePreviewParam
import io.element.android.features.logout.impl.LogoutView
import io.element.android.features.logout.impl.R
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.dialogs.ListDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.spiral.SignOutUnreachableException
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Placeholders wait this long before they show (W10 § 1 rule 3). */
internal val PLACEHOLDER_DELAY: Duration = 250.milliseconds

/**
 * Spiral's sign-out (W10 § 8.8, A16-A17-A20 § 6.4; iOS `UserSessionFlowCoordinator.runLogoutFlow`): «Sign out», not «Remove this
 * device» (decision 187). Not the last device: one question. The last device without recovery, or without a key backup: what is at
 * stake, with Sign out and Settings. Everything else, and the sign-out itself, as upstream's [LogoutView].
 */
@Composable
fun SpiralLogoutView(
    state: LogoutState,
    onDismiss: () -> Unit,
    onGenerateRecoveryKeyClick: (isReplacingExistingKey: Boolean) -> Unit,
    onCheckRecoveryKeyClick: () -> Unit,
    onOpenSettingsClick: () -> Unit,
    onLearnMoreClick: () -> Unit,
    unknown: SignOutWaitState,
    modifier: Modifier = Modifier,
) {
    val onSignOut = { state.eventSink(LogoutEvent.Logout(ignoreSdkError = false)) }
    val isAsked = state.logoutAction.isUninitialized()
    when {
        // Signed out: the session's screens go; upstream's question would flash in between
        state.logoutAction.isSuccess() -> ProgressDialog(text = stringResource(R.string.screen_signout_in_progress_dialog_content))
        // Cancel leaves the sign-out, as on iPhone, and doesn't ask «Sign out?» again
        state.logoutAction.errorOrNull() is SignOutUnreachableException -> SignOutUnreachableDialog(
            onSignOutAnyway = { state.eventSink(LogoutEvent.Logout(ignoreSdkError = true)) },
            onDismiss = onDismiss,
            modifier = modifier,
        )
        // Stays until it is answered, also when the app learns more meanwhile: nothing changes under a finger
        isAsked && unknown.wait == SignOutWait.NoServer -> SignOutUnreachableDialog(
            onSignOutAnyway = unknown.onSignOutAnyway,
            onDismiss = onDismiss,
            modifier = modifier,
            isOnlyDeviceUnknown = true,
        )
        isAsked && unknown.wait == SignOutWait.Checking -> ProgressDialog(text = stringResource(CommonStrings.common_loading))
        isAsked && unknown.wait == SignOutWait.Failed -> ErrorDialog(content = stringResource(CommonStrings.error_unknown), onSubmit = onDismiss)
        isAsked && state.confirmation == LogoutConfirmation.Loading && unknown.wait == SignOutWait.Confirmation -> LoadingConfirmation(onDismiss = onDismiss)
        isAsked && (state.confirmation == LogoutConfirmation.NoRecovery || unknown.wait == SignOutWait.OnlyDevice) -> LastDeviceDialog(
            title = stringResource(R.string.screen_signout_recovery_disabled_title),
            content = stringResource(R.string.screen_signout_recovery_disabled_subtitle),
            onSignOut = if (unknown.wait == SignOutWait.OnlyDevice) unknown.onSignOutWarned else onSignOut,
            onOpenSettingsClick = onOpenSettingsClick,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        isAsked && state.confirmation == LogoutConfirmation.OtherVerifiedDevice -> ConfirmationDialog(
            modifier = modifier,
            title = stringResource(SpiralStrings.screen_signout_confirmation_dialog_title_spiral),
            content = stringResource(SpiralStrings.screen_signout_confirmation_dialog_content_spiral),
            submitText = stringResource(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral),
            destructiveSubmit = true,
            onSubmitClick = onSignOut,
            onDismiss = onDismiss,
        )
        isAsked && state.confirmation == LogoutConfirmation.KeyBackupDisabled -> LastDeviceDialog(
            title = stringResource(R.string.screen_signout_key_backup_disabled_title),
            content = stringResource(R.string.screen_signout_key_backup_disabled_subtitle),
            onSignOut = onSignOut,
            onOpenSettingsClick = onOpenSettingsClick,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        else -> LogoutView(
            state = state,
            onDismiss = onDismiss,
            onGenerateRecoveryKeyClick = onGenerateRecoveryKeyClick,
            onCheckRecoveryKeyClick = onCheckRecoveryKeyClick,
            onOpenSettingsClick = onOpenSettingsClick,
            onLearnMoreClick = onLearnMoreClick,
            modifier = modifier,
        )
    }
}

@Composable
private fun LastDeviceDialog(
    title: String,
    content: String,
    onSignOut: () -> Unit,
    onOpenSettingsClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ConfirmationDialog(
        modifier = modifier,
        title = title,
        content = content,
        submitText = stringResource(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral),
        cancelText = stringResource(CommonStrings.common_settings),
        destructiveSubmit = true,
        onSubmitClick = onSignOut,
        onCancelClick = onOpenSettingsClick,
        onDismiss = onDismiss,
    )
}

/** Before the page knows which question to ask: the shape of the short one, with Sign out off. How long is [SignOutWaitPresenter]'s. */
@Composable
private fun LoadingConfirmation(onDismiss: () -> Unit) {
    val isPreview = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY)
        isShown = true
    }
    if (isShown) {
        val loading = stringResource(CommonStrings.common_loading)
        ListDialog(
            modifier = Modifier.testTag(TestTags.spiralSignOutLoading),
            title = stringResource(SpiralStrings.screen_signout_confirmation_dialog_title_spiral),
            submitText = stringResource(SpiralStrings.screen_signout_confirmation_dialog_submit_spiral),
            destructiveSubmit = true,
            enabled = false,
            onSubmit = {},
            onDismissRequest = onDismiss,
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics { contentDescription = loading },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaceholderAtom(width = 240.dp, height = 14.dp)
                    PlaceholderAtom(width = 200.dp, height = 14.dp)
                    PlaceholderAtom(width = 120.dp, height = 14.dp)
                }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralLogoutViewPreview(@PreviewParameter(LogoutStatePreviewParam::class) state: LogoutState) = ElementPreview {
    SpiralLogoutView(
        state = state,
        onDismiss = {},
        onGenerateRecoveryKeyClick = {},
        onCheckRecoveryKeyClick = {},
        onOpenSettingsClick = {},
        onLearnMoreClick = {},
        unknown = SignOutWaitState(SignOutWait.Confirmation, onSignOutAnyway = {}, onSignOutWarned = {}),
    )
}
