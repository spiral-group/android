/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 * Modified 2026 by the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import im.vector.app.features.analytics.plan.Interaction
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roomdetails.impl.R
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.compose.LocalAnalyticsService
import io.element.android.services.analyticsproviders.api.trackers.captureInteraction

/*
 * Element's rows of room details (RoomDetailsView.kt), drawn by Spiral's page: the Notifications row holds its place, disabled, while
 * the mode is read (`null`), and the Profile row can be disabled while the other member is read.
 */

@Composable
internal fun NotificationItem(
    isDefaultMode: Boolean?,
    openRoomNotificationSettings: () -> Unit,
) {
    val subtitle = if (isDefaultMode != false) {
        stringResource(R.string.screen_room_details_notification_mode_default)
    } else {
        stringResource(R.string.screen_room_details_notification_mode_custom)
    }
    ListItem(
        enabled = isDefaultMode != null,
        content = { Text(text = stringResource(R.string.screen_room_details_notification_title)) },
        // While the mode is read, its line holds the height, unseen and unread
        supportingContent = { Text(text = subtitle, modifier = if (isDefaultMode == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Notifications())),
        onClick = openRoomNotificationSettings,
    )
}

@Composable
internal fun SecurityAndPrivacyItem(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        content = { Text(stringResource(R.string.screen_room_details_security_and_privacy_title)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Lock())),
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
internal fun ProfileItem(
    verificationState: UserProfileVerificationState,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    ListItem(
        enabled = enabled,
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.UserProfile())),
        content = { Text(stringResource(id = R.string.screen_room_details_profile_row_title)) },
        trailingContent = when (verificationState) {
            UserProfileVerificationState.VERIFIED -> ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.Verified()),
                tintColor = ElementTheme.colors.iconSuccessPrimary,
            )
            UserProfileVerificationState.VERIFICATION_VIOLATION -> ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.ErrorSolid()),
                tintColor = ElementTheme.colors.iconCriticalPrimary,
            )
            UserProfileVerificationState.UNKNOWN, UserProfileVerificationState.UNVERIFIED -> null
        },
        onClick = onClick,
    )
}

/** «People»: a group's people, its agents left out; no number before its members are read (`null`), as the Agents row beside it. */
@Composable
internal fun MembersItem(
    memberCount: Long?,
    hasVerificationViolations: Boolean,
    openRoomMemberList: () -> Unit,
) {
    ListItem(
        content = { Text(stringResource(CommonStrings.common_people)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.User())),
        trailingContent = if (hasVerificationViolations) {
            ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.ErrorSolid()),
                tintColor = ElementTheme.colors.textCriticalPrimary,
            )
        } else {
            memberCount?.let { ListItemContent.Text(it.toString()) }
        },
        onClick = openRoomMemberList,
    )
}

/** A group's agents (A20, W10 § 7.2, W6 S10): their count once read, no number before a read or after a failed first one; the chat's tools on a tap. */
@Composable
internal fun AgentsItem(agentsCount: Int?, onClick: () -> Unit) {
    ListItem(
        content = { Text(stringResource(SpiralStrings.screen_room_details_agents)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Extensions())),
        trailingContent = agentsCount?.let { ListItemContent.Text(it.toString()) },
        onClick = onClick,
        modifier = Modifier.testTag(SpiralRoomDetailsTags.AGENTS),
    )
}

@Composable
internal fun PinnedMessagesItem(
    pinnedMessagesCount: Int?,
    onPinnedMessagesClick: () -> Unit,
) {
    val analyticsService = LocalAnalyticsService.current
    ListItem(
        content = { Text(stringResource(R.string.screen_room_details_pinned_events_row_title)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Pin())),
        trailingContent =
            if (pinnedMessagesCount == null) {
                ListItemContent.Custom {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                }
            } else {
                ListItemContent.Text(pinnedMessagesCount.toString())
            },
        onClick = {
            analyticsService.captureInteraction(Interaction.Name.PinnedMessageRoomInfoButton)
            onPinnedMessagesClick()
        }
    )
}

@Composable
internal fun PollsItem(
    openPollHistory: () -> Unit,
) {
    ListItem(
        content = { Text(stringResource(R.string.screen_polls_history_title)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Polls())),
        onClick = openPollHistory,
    )
}

/** The room's threads (decision 344): Interactive Posts make threads, and their list lives here, out of the chat. */
@Composable
internal fun ThreadsItem(
    onClick: () -> Unit,
) {
    ListItem(
        content = { Text(stringResource(CommonStrings.common_threads)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Threads())),
        onClick = onClick,
    )
}

@Composable
internal fun MediaGalleryItem(
    onClick: () -> Unit,
) {
    ListItem(
        content = { Text(stringResource(R.string.screen_room_details_media_gallery_title)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Image())),
        onClick = onClick,
    )
}

@Composable
internal fun DebugInfoSection(
    roomId: RoomId,
    roomVersion: String?,
    onCopyRoomIdClick: () -> Unit,
) {
    PreferenceCategory {
        ListItem(
            content = {
                Text("Internal room ID")
            },
            supportingContent = {
                Text(
                    text = roomId.value,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Code())),
            trailingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Copy())),
            onClick = onCopyRoomIdClick,
        )
        ListItem(
            content = {
                Text("Room version")
            },
            supportingContent = {
                Text(
                    text = roomVersion ?: "Unknown",
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Info())),
        )
    }
}

/** A group's people rows with the Agents row (A20): its count read, and before (or after a failed) read, no number. */
@PreviewsDayNight
@Composable
internal fun AgentsItemPreview() = ElementPreview {
    Column {
        PreferenceCategory {
            MembersItem(memberCount = 32, hasVerificationViolations = false, openRoomMemberList = {})
            AgentsItem(agentsCount = 2, onClick = {})
        }
        PreferenceCategory {
            MembersItem(memberCount = 5, hasVerificationViolations = false, openRoomMemberList = {})
            AgentsItem(agentsCount = null, onClick = {})
        }
    }
}
