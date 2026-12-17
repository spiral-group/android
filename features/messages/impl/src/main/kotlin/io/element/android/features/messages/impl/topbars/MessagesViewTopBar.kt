/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.topbars

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag // AGENT-PLATFORM
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.MessagesMenuActions
import io.element.android.features.messages.impl.SharedHistoryIcon
import io.element.android.features.messages.impl.spiral.ui.HEADER_BADGES_TAG // AGENT-PLATFORM
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.features.roomcall.api.anOngoingCallState
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.avatar.anAvatarData
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.preview.ROOM_NAME
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.ui.components.DisplayNameWithStatus
import io.element.android.libraries.matrix.ui.components.aMatrixUserList
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun MessagesViewTopBar(
    roomName: String?,
    roomAvatar: AvatarData,
    isTombstoned: Boolean,
    heroes: ImmutableList<AvatarData>,
    dmUserIdentityState: IdentityState?,
    sharedHistoryIcon: SharedHistoryIcon,
    dmUserStatus: DisplayedStatus?,
    onRoomDetailsClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    isDm: Boolean = false, // AGENT-PLATFORM
    subtitle: @Composable () -> Unit = {}, // AGENT-PLATFORM: presence, members or typing under the name (W3 § 14)
    menuActions: @Composable RowScope.() -> Unit,
) {
    TopAppBar(
        modifier = modifier.padding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()),
        navigationIcon = {
            BackButton(onClick = onBackClick)
        },
        title = {
            val roundedCornerShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(roundedCornerShape)
                    .clickable { onRoomDetailsClick() }
                    .semantics { heading() },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val titleModifier = Modifier.weight(1f, fill = false)
                RoomAvatarAndNameRow(
                    roomName = roomName,
                    roomAvatar = roomAvatar,
                    isTombstoned = isTombstoned,
                    heroes = heroes,
                    isDm = isDm, // AGENT-PLATFORM
                    dmUserStatus = dmUserStatus,
                    modifier = titleModifier,
                    subtitle = subtitle, // AGENT-PLATFORM
                    // AGENT-PLATFORM: the badges sit on the name's line, as on iOS, not centred beside both lines
                    // AGENT-PLATFORM: without a badge nothing follows the name, not even the row's gap
                    hasNameBadges = dmUserIdentityState == IdentityState.Verified || // AGENT-PLATFORM
                        dmUserIdentityState == IdentityState.VerificationViolation || // AGENT-PLATFORM
                        sharedHistoryIcon != SharedHistoryIcon.NONE, // AGENT-PLATFORM
                    nameTrailing = {
                        // AGENT-PLATFORM
                        val iconModifier = Modifier.size(16.dp) // AGENT-PLATFORM: moved

                        when (dmUserIdentityState) { // AGENT-PLATFORM: moved
                            IdentityState.Verified -> { // AGENT-PLATFORM: moved
                                Icon( // AGENT-PLATFORM: moved
                                    modifier = iconModifier, // AGENT-PLATFORM: moved
                                    imageVector = CompoundIcons.Verified(), // AGENT-PLATFORM: moved
                                    tint = ElementTheme.colors.iconSuccessPrimary, // AGENT-PLATFORM: moved
                                    contentDescription = null, // AGENT-PLATFORM: moved
                                ) // AGENT-PLATFORM: moved
                            } // AGENT-PLATFORM: moved
                            IdentityState.VerificationViolation -> { // AGENT-PLATFORM: moved
                                Icon( // AGENT-PLATFORM: moved
                                    modifier = iconModifier, // AGENT-PLATFORM: moved
                                    imageVector = CompoundIcons.ErrorSolid(), // AGENT-PLATFORM: moved
                                    tint = ElementTheme.colors.iconCriticalPrimary, // AGENT-PLATFORM: moved
                                    contentDescription = null, // AGENT-PLATFORM: moved
                                ) // AGENT-PLATFORM: moved
                            } // AGENT-PLATFORM: moved
                            else -> Unit // AGENT-PLATFORM: moved
                        } // AGENT-PLATFORM: moved

                        when (sharedHistoryIcon) { // AGENT-PLATFORM: moved
                            SharedHistoryIcon.NONE -> Unit // AGENT-PLATFORM: moved
                            SharedHistoryIcon.SHARED -> Icon( // AGENT-PLATFORM: moved
                                modifier = iconModifier, // AGENT-PLATFORM: moved
                                imageVector = CompoundIcons.History(), // AGENT-PLATFORM: moved
                                tint = ElementTheme.colors.iconInfoPrimary, // AGENT-PLATFORM: moved
                                contentDescription = stringResource(CommonStrings.common_shared_history), // AGENT-PLATFORM: moved
                            ) // AGENT-PLATFORM: moved
                            SharedHistoryIcon.WORLD_READABLE -> Icon( // AGENT-PLATFORM: moved
                                modifier = iconModifier, // AGENT-PLATFORM: moved
                                imageVector = CompoundIcons.UserProfileSolid(), // AGENT-PLATFORM: moved
                                tint = ElementTheme.colors.iconInfoPrimary, // AGENT-PLATFORM: moved
                                contentDescription = stringResource(CommonStrings.common_world_readable_history), // AGENT-PLATFORM: moved
                            ) // AGENT-PLATFORM: moved
                        } // AGENT-PLATFORM: moved
                    }, // AGENT-PLATFORM
                ) // AGENT-PLATFORM: moved
            }
        },
        actions = menuActions,
        windowInsets = WindowInsets(0.dp)
    )
}

@Composable
private fun RoomAvatarAndNameRow(
    roomName: String?,
    roomAvatar: AvatarData,
    heroes: ImmutableList<AvatarData>,
    isTombstoned: Boolean,
    isDm: Boolean, // AGENT-PLATFORM
    dmUserStatus: DisplayedStatus?,
    modifier: Modifier = Modifier,
    subtitle: @Composable () -> Unit = {}, // AGENT-PLATFORM
    hasNameBadges: Boolean = false, // AGENT-PLATFORM
    nameTrailing: @Composable RowScope.() -> Unit = {}, // AGENT-PLATFORM: the badges after the name
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(
            avatarData = roomAvatar,
            avatarType = AvatarType.Room(
                isDm = isDm, // AGENT-PLATFORM
                heroes = heroes,
                isTombstoned = isTombstoned,
            ),
        )
        // AGENT-PLATFORM: the name over the second line (W3 § 14); upstream's name, moved into the column
        Column(modifier = Modifier.padding(start = 8.dp)) {
            // AGENT-PLATFORM
            Row( // AGENT-PLATFORM: the name and its badges on one line
                verticalAlignment = Alignment.CenterVertically, // AGENT-PLATFORM
                horizontalArrangement = Arrangement.spacedBy(4.dp), // AGENT-PLATFORM
            ) {
                // AGENT-PLATFORM
                DisplayNameWithStatus( // AGENT-PLATFORM: moved
                    name = roomName ?: stringResource(CommonStrings.common_no_room_name), // AGENT-PLATFORM: moved
                    status = dmUserStatus, // AGENT-PLATFORM: moved
                    style = ElementTheme.typography.fontBodyLgMedium, // AGENT-PLATFORM: moved
                    modifier = Modifier.weight(1f, fill = false), // AGENT-PLATFORM: a long name gives way to the badges
                    nameColor = ElementTheme.colors.textPrimary, // AGENT-PLATFORM: moved
                    nameFontStyle = FontStyle.Italic.takeIf { roomName == null }, // AGENT-PLATFORM: moved
                ) // AGENT-PLATFORM: moved
                if (hasNameBadges) { // AGENT-PLATFORM
                    Row( // AGENT-PLATFORM: the badges, found by HeaderLayoutTest on the name's line
                        modifier = Modifier.testTag(HEADER_BADGES_TAG), // AGENT-PLATFORM
                        verticalAlignment = Alignment.CenterVertically, // AGENT-PLATFORM
                        horizontalArrangement = Arrangement.spacedBy(4.dp), // AGENT-PLATFORM
                        content = nameTrailing, // AGENT-PLATFORM
                    ) // AGENT-PLATFORM
                } // AGENT-PLATFORM
            } // AGENT-PLATFORM
            subtitle() // AGENT-PLATFORM
        }
    }
}

@PreviewsDayNight
@Composable
internal fun MessagesViewTopBarPreview() = ElementPreview {
    @Composable
    fun AMessagesViewTopBar(
        roomName: String? = ROOM_NAME,
        roomAvatar: AvatarData = anAvatarData(
            name = ROOM_NAME,
            size = AvatarSize.TimelineRoom,
        ),
        isTombstoned: Boolean = false,
        heroes: ImmutableList<AvatarData> = persistentListOf(),
        roomCallState: RoomCallState = RoomCallState.Unavailable,
        dmUserIdentityState: IdentityState? = null,
        sharedHistoryIcon: SharedHistoryIcon = SharedHistoryIcon.NONE,
        dmUserStatus: DisplayedStatus? = null, // AGENT-PLATFORM: no threads button (decision 344)
    ) = MessagesViewTopBar(
        roomName = roomName,
        roomAvatar = roomAvatar,
        isTombstoned = isTombstoned,
        heroes = heroes,
        dmUserIdentityState = dmUserIdentityState,
        sharedHistoryIcon = sharedHistoryIcon,
        dmUserStatus = dmUserStatus,
        onRoomDetailsClick = {},
        onBackClick = {},
        menuActions = {
            MessagesMenuActions(
                roomCallState = roomCallState, // AGENT-PLATFORM: no threads button (decision 344)
                onJoinCallClick = {},
            )
        }
    )
    Column {
        AMessagesViewTopBar()
        HorizontalDivider()
        AMessagesViewTopBar(
            heroes = aMatrixUserList().map { it.getAvatarData(AvatarSize.TimelineRoom) }.toImmutableList(),
            roomCallState = anOngoingCallState(),
        )
        HorizontalDivider()
        AMessagesViewTopBar(
            roomName = null,
            roomCallState = anOngoingCallState(canJoinCall = false),
        )
        HorizontalDivider()
        AMessagesViewTopBar(
            roomName = "A DM with a very very very long name",
            roomAvatar = anAvatarData(
                size = AvatarSize.TimelineRoom,
                url = "https://some-avatar.jpg"
            ),
            roomCallState = aStandByCallState(canStartCall = false),
            dmUserIdentityState = IdentityState.Verified
        )
        HorizontalDivider()
        // AGENT-PLATFORM: a 1:1 chat's phone and camera beside a long name (P2)
        AMessagesViewTopBar(
            roomName = "A DM with a very very very long name",
            roomCallState = aStandByCallState(isDM = true),
        )
        HorizontalDivider()
        // AGENT-PLATFORM: a group's one call button, which opens a voice/video menu, beside a long name (P2)
        AMessagesViewTopBar(
            roomName = "A room with a very very very long name",
            roomCallState = aStandByCallState(),
        )
        HorizontalDivider()
        AMessagesViewTopBar(
            roomName = "A DM with a very very very long name",
            isTombstoned = true,
            dmUserIdentityState = IdentityState.VerificationViolation
        )
        HorizontalDivider()
        AMessagesViewTopBar(
            roomName = "A DM with shared history",
            dmUserIdentityState = IdentityState.Verified,
            sharedHistoryIcon = SharedHistoryIcon.SHARED,
        )
        HorizontalDivider()
        AMessagesViewTopBar(
            roomName = "A room with world_readable history",
            sharedHistoryIcon = SharedHistoryIcon.WORLD_READABLE,
        )
        HorizontalDivider()
        AMessagesViewTopBar(
            roomName = "A DM with a very very very long name",
            dmUserIdentityState = IdentityState.Verified,
            dmUserStatus = DisplayedStatus.InCall(0L)
        )
    }
}
