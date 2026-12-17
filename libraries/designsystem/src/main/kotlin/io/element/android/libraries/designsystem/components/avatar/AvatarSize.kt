/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.components.avatar

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
enum class AvatarSize(val dp: Dp) {
    CurrentUserTopBar(32.dp),
    CurrentRoomTopBar(32.dp),

    IncomingCall(120.dp), // AGENT-PLATFORM: 140
    RoomDetailsHeader(96.dp),
    RoomListItem(52.dp),
    SearchRoomListItem(32.dp),
    ThreadsListItem(52.dp),

    SpaceListItem(52.dp),

    RoomSelectRoomListItem(32.dp), // AGENT-PLATFORM: 36

    UserPreference(52.dp),

    UserHeader(96.dp),
    UserListItem(32.dp), // AGENT-PLATFORM: 36
    AccountInfoUser(32.dp), // AGENT-PLATFORM: 36

    SelectedUser(52.dp),
    SelectedRoom(52.dp), // AGENT-PLATFORM: 56

    DmCluster(96.dp), // AGENT-PLATFORM: 75

    TimelineRoom(32.dp),
    TimelineSender(32.dp),
    TimelineReadReceipt(16.dp),
    TimelineThreadLatestEventSender(24.dp),

    ComposerAlert(32.dp),

    ReadReceiptList(32.dp),

    MessageActionSender(32.dp),

    RoomInviteItem(52.dp),
    InviteSender(16.dp),

    EditRoomDetails(52.dp), // AGENT-PLATFORM: 64
    EditSpaceDetails(96.dp),
    RoomListManageUser(96.dp),

    NotificationsOptIn(32.dp),

    CustomRoomNotificationSetting(32.dp), // AGENT-PLATFORM: 36

    RoomDirectoryItem(32.dp), // AGENT-PLATFORM: 36

    EditProfileDetails(96.dp),

    Suggestion(32.dp),

    KnockRequestItem(52.dp),
    KnockRequestBanner(32.dp),

    MediaSender(52.dp),

    DmCreationConfirmation(52.dp), // AGENT-PLATFORM: 64

    OrganizationHeader(52.dp), // AGENT-PLATFORM: 64
    SpaceHeader(52.dp), // AGENT-PLATFORM: 64
    RoomPreviewHeader(52.dp), // AGENT-PLATFORM: 64
    RoomPreviewInviter(52.dp), // AGENT-PLATFORM: 56
    SpaceMember(24.dp),
    LeaveSpaceRoom(32.dp),
    SelectParentSpace(32.dp),
    AccountItem(32.dp),
    OtherAccountItem(20.dp),
    LocationPin(32.dp),
    ActiveCallItem(20.dp)
}
