/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.ftue.impl.notifications.NotificationsOptInEvent
import io.element.android.features.ftue.impl.notifications.NotificationsOptInState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.designsystem.spiral.SpiralFirstRunPage
import io.element.android.libraries.designsystem.spiral.SpiralFirstRunRow
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.permissions.api.aPermissionsState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Upstream's notifications question in Spiral's look (board 2.3, iOS `NotificationPermissionsScreen`): Spark listening, what the
 * notifications are for, Allow and Not now. Upstream's presenter asks the system. Back does nothing: the person answers.
 */
@Composable
internal fun SpiralNotificationsOptInView(
    state: NotificationsOptInState,
    modifier: Modifier = Modifier,
) {
    BackHandler {}
    SpiralFirstRunPage(
        modifier = modifier,
        spark = Spark.Listen,
        sparkBadge = CompoundIcons.NotificationsSolid(),
        title = stringResource(SpiralStrings.screen_notification_optin_spiral_title),
        content = {
            Text(
                text = stringResource(SpiralStrings.screen_notification_optin_spiral_subtitle),
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))
            Column(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SpiralFirstRunRow(
                    icon = CompoundIcons.Chat(),
                    title = stringResource(SpiralStrings.screen_notification_optin_messages_title),
                    subtitle = stringResource(SpiralStrings.screen_notification_optin_messages_subtitle),
                )
                SpiralFirstRunRow(
                    icon = CompoundIcons.VoiceCall(),
                    title = stringResource(SpiralStrings.screen_notification_optin_calls_title),
                    subtitle = stringResource(SpiralStrings.screen_notification_optin_calls_subtitle),
                )
                SpiralFirstRunRow(
                    icon = CompoundIcons.Host(),
                    title = stringResource(SpiralStrings.screen_notification_optin_assistant_title),
                    subtitle = stringResource(SpiralStrings.screen_notification_optin_assistant_subtitle),
                )
            }
        },
        buttons = {
            Button(
                text = stringResource(SpiralStrings.screen_notification_optin_allow),
                onClick = { state.eventSink(NotificationsOptInEvent.ContinueClicked) },
                size = ButtonSize.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.spiralNotificationsAllow),
            )
            TextButton(
                text = stringResource(CommonStrings.action_not_now),
                onClick = { state.eventSink(NotificationsOptInEvent.NotNowClicked) },
                size = ButtonSize.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.spiralNotificationsNotNow),
            )
        },
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralNotificationsOptInViewPreview() = ElementPreview {
    SpiralNotificationsOptInView(state = NotificationsOptInState(notificationsPermissionState = aPermissionsState(showDialog = false), eventSink = {}))
}
