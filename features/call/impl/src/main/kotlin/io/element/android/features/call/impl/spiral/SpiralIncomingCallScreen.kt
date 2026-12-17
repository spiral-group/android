/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.call.impl.ui.CallNotificationDataPreviewParam
import io.element.android.features.call.impl.ui.IncomingCallAlert
import io.element.android.features.spiralcall.impl.ui.CallBackground
import io.element.android.features.spiralcall.impl.ui.callColors
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Spiral's incoming call, as iOS `NativeCallIncomingScreen` (W7 § 9): the call's wash, the caller's avatar,
 * «Spiral audio call», the caller, «is calling…»; Decline on the start side, Accept on the end side, as iPhone and the board.
 */
@Composable
internal fun SpiralIncomingCallScreen(
    notificationData: CallNotificationData,
    onAnswer: (CallNotificationData) -> Unit,
    onCancel: () -> Unit,
    isAnswering: Boolean = false,
    alert: IncomingCallAlert? = null,
    onDismissAlert: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val colors = callColors()
    CallBackground {
        Column(
            modifier = Modifier.fillMaxSize().systemBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Avatar(
                    avatarData = AvatarData(
                        id = notificationData.senderId.value,
                        name = notificationData.senderName,
                        url = notificationData.avatarUrl,
                        size = AvatarSize.IncomingCall,
                    ),
                    avatarType = AvatarType.User,
                )
                Spacer(modifier = Modifier.height(32.dp))
                Text(
                    text = stringResource(
                        if (notificationData.audioOnly) SpiralStrings.screen_native_call_incoming_voice else SpiralStrings.screen_native_call_incoming_video
                    ),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(8.dp))
                // The sender name is getDisambiguatedDisplayName, the ID when there is no name: an ID reads left to right in RTL
                val caller = notificationData.senderName ?: notificationData.senderId.value
                Text(
                    text = caller,
                    style = ElementTheme.typography.fontHeadingLgBold.let { if (MatrixPatterns.isUserId(caller)) it.forMatrixId() else it },
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(modifier = Modifier.height(8.dp))
                // Once answered, the call's session is opened before its screen comes, which on a bad network can take seconds (the room's
                // members are read first): the line says so in its place, as the call's screen will, and TalkBack reads the change
                Text(
                    text = stringResource(
                        if (isAnswering) SpiralStrings.screen_native_call_status_connecting else SpiralStrings.screen_native_call_incoming_is_calling
                    ),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 48.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ActionButton(
                    onClick = onCancel,
                    enabled = !isAnswering,
                    icon = CompoundIcons.EndCall(),
                    title = stringResource(CommonStrings.action_decline),
                    backgroundColor = colors.hangUp,
                    contentColor = colors.onSolid,
                    titleColor = colors.ink,
                )
                ActionButton(
                    onClick = { onAnswer(notificationData) },
                    enabled = !isAnswering,
                    icon = if (notificationData.audioOnly) CompoundIcons.VoiceCallSolid() else CompoundIcons.VideoCallSolid(),
                    title = stringResource(CommonStrings.action_accept),
                    backgroundColor = colors.answer,
                    contentColor = colors.onSolid,
                    titleColor = colors.ink,
                )
            }
        }
        when (alert) {
            IncomingCallAlert.MicrophoneDenied -> ConfirmationDialog(
                title = stringResource(SpiralStrings.spiral_call_microphone_denied_title),
                content = stringResource(SpiralStrings.spiral_call_microphone_denied_message),
                submitText = stringResource(SpiralStrings.screen_native_call_camera_denied_settings),
                onSubmitClick = onOpenSettings,
                onDismiss = onDismissAlert,
            )
            IncomingCallAlert.CouldNotConnect -> ErrorDialog(
                title = stringResource(SpiralStrings.screen_native_call_error_title),
                content = stringResource(SpiralStrings.screen_native_call_failure_connect),
                onSubmit = onDismissAlert,
            )
            null -> Unit
        }
    }
}

@Composable
private fun ActionButton(
    onClick: () -> Unit,
    enabled: Boolean,
    icon: ImageVector,
    title: String,
    backgroundColor: Color,
    contentColor: Color,
    titleColor: Color,
) {
    Column(
        modifier = Modifier.width(120.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        FilledIconButton(
            modifier = Modifier.size(76.dp),
            onClick = onClick,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = backgroundColor,
                contentColor = contentColor,
            )
        ) {
            Icon(
                modifier = Modifier.size(32.dp),
                imageVector = icon,
                contentDescription = title,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = titleColor,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralIncomingCallScreenPreview(
    @PreviewParameter(CallNotificationDataPreviewParam::class) state: CallNotificationData,
) = ElementPreview {
    SpiralIncomingCallScreen(
        notificationData = state,
        onAnswer = {},
        onCancel = {},
    )
}
