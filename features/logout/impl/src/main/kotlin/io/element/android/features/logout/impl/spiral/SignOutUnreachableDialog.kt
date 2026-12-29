/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The server can't be told of the sign-out, so the device would stay in the account's list: whether to leave all the same (operator,
 * 2026-12-22; iOS `SignOutQuestion`). A server that answered and refused keeps Element's words.
 */
@Composable
internal fun SignOutUnreachableDialog(
    onSignOutAnyway: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** The app was opened without the server, so nobody could warn that the encrypted chats may go with this device. */
    isOnlyDeviceUnknown: Boolean = false,
) {
    val question = stringResource(SpiralStrings.screen_signout_server_unreachable_content_spiral)
    ConfirmationDialog(
        modifier = modifier,
        title = stringResource(SpiralStrings.screen_signout_server_unreachable_title_spiral),
        content = if (isOnlyDeviceUnknown) {
            question + "\n\n" + stringResource(SpiralStrings.screen_signout_server_unreachable_only_device_spiral)
        } else {
            question
        },
        submitText = stringResource(SpiralStrings.screen_signout_server_unreachable_submit_spiral),
        destructiveSubmit = true,
        onSubmitClick = onSignOutAnyway,
        onDismiss = onDismiss,
    )
}

internal class OnlyDeviceUnknownBooleanPreviewParam : PreviewParameterProvider<Boolean> {
    override val values = sequenceOf(false, true)
}

@PreviewsDayNight
@Composable
internal fun SignOutUnreachableDialogPreview(@PreviewParameter(OnlyDeviceUnknownBooleanPreviewParam::class) isOnlyDeviceUnknown: Boolean) = ElementPreview {
    SignOutUnreachableDialog(onSignOutAnyway = {}, onDismiss = {}, isOnlyDeviceUnknown = isOnlyDeviceUnknown)
}
