/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.notifications

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewParameter
import io.element.android.libraries.designsystem.preview.ElementPreviewDark
import io.element.android.libraries.designsystem.preview.ElementPreviewLight
import io.element.android.libraries.designsystem.preview.PreviewWithHeight1280

/**
 * The UnifiedPush notice's four states alone (A13 § 10), drawn as upstream's notification settings previews draw them: the
 * operator approved this look (2026-11-29), and Spiral records references of its own previews only, never upstream's states.
 */
@PreviewWithHeight1280
@Composable
internal fun SpiralUnifiedPushNoticeLightPreview(
    @PreviewParameter(UnifiedPushNoticeNotificationSettingsStatePreviewParam::class) state: NotificationSettingsState
) = ElementPreviewLight { UnifiedPushNoticeContent(state) }

@PreviewWithHeight1280
@Composable
internal fun SpiralUnifiedPushNoticeDarkPreview(
    @PreviewParameter(UnifiedPushNoticeNotificationSettingsStatePreviewParam::class) state: NotificationSettingsState
) = ElementPreviewDark { UnifiedPushNoticeContent(state) }

@Composable
private fun UnifiedPushNoticeContent(state: NotificationSettingsState) {
    NotificationSettingsView(
        state = state,
        onBackClick = {},
        onOpenEditDefault = {},
        onTroubleshootNotificationsClick = {},
    )
}
