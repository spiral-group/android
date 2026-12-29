/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.members

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roomdetails.impl.R
import io.element.android.features.roomdetails.impl.spiral.MemberRowPlaceholders // AGENT-PLATFORM
import io.element.android.features.roomdetails.impl.spiral.MembersLoadFailed // AGENT-PLATFORM
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.SearchField
import io.element.android.libraries.designsystem.theme.components.SegmentedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.designsystem.utils.scaffoldScrollableContentInsets
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost // AGENT-PLATFORM
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.toMatrixUser
import io.element.android.libraries.matrix.ui.components.MatrixUserRow
import io.element.android.libraries.matrix.ui.model.getBestName // AGENT-PLATFORM
import io.element.android.libraries.matrix.ui.spiral.presenceWords // AGENT-PLATFORM
import io.element.android.libraries.spiralrules.presence.Presence // AGENT-PLATFORM
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap // AGENT-PLATFORM
import kotlinx.collections.immutable.persistentListOf

@Composable
fun RoomMemberListView(
    state: RoomMemberListState,
    navigator: RoomMemberListNavigator,
    modifier: Modifier = Modifier,
) {
    fun onSelectUser(roomMember: RoomMember) {
        state.eventSink(RoomMemberListEvent.RoomMemberSelected(roomMember))
    }

    Scaffold(
        modifier = modifier,
        // AGENT-PLATFORM: a read that failed with members cached says so
        snackbarHost = { SnackbarHost(rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)) },
        topBar = {
            RoomMemberListTopBar(
                canInvite = state.canInvite,
                onBackClick = navigator::exitRoomMemberList,
                onInviteClick = navigator::openInviteMembers,
            )
        },
        contentWindowInsets = scaffoldScrollableContentInsets,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .consumeWindowInsets(padding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SearchField(
                state = state.searchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()),
                placeholder = stringResource(CommonStrings.common_search_for_someone),
            )
            RoomMemberList(
                roomMembersData = state.filteredRoomMembers,
                selectedSection = state.selectedSection,
                showBannedSection = state.showBannedSection,
                searchQuery = state.searchQuery.text.toString(),
                onSelectedSectionChange = { state.eventSink(RoomMemberListEvent.ChangeSelectedSection(it)) },
                onSelectUser = ::onSelectUser,
                onRetry = { state.eventSink(RoomMemberListEvent.Retry) }, // AGENT-PLATFORM
                presences = state.presences, // AGENT-PLATFORM
                onVisibleMembersChange = { state.eventSink(RoomMemberListEvent.VisibleMembersChanged(it)) }, // AGENT-PLATFORM
            )
        }
    }
}

@Composable
private fun RoomMemberList(
    roomMembersData: AsyncData<RoomMembers>,
    selectedSection: SelectedSection,
    showBannedSection: Boolean,
    searchQuery: String,
    onSelectedSectionChange: (SelectedSection) -> Unit,
    onSelectUser: (RoomMember) -> Unit,
    onRetry: () -> Unit, // AGENT-PLATFORM
    presences: ImmutableMap<UserId, Presence>, // AGENT-PLATFORM
    onVisibleMembersChange: (Set<UserId>) -> Unit, // AGENT-PLATFORM
) {
    val listState = rememberLazyListState() // AGENT-PLATFORM
    ReportVisibleMembers(listState, onVisibleMembersChange) // AGENT-PLATFORM
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        state = listState, // AGENT-PLATFORM
        contentPadding = lazyColumnContentPadding,
    ) {
        stickyHeader {
            Column {
                AnimatedVisibility(visible = showBannedSection) {
                    val segmentedButtonTitles = persistentListOf(
                        stringResource(id = R.string.screen_room_member_list_mode_members),
                        stringResource(id = R.string.screen_room_member_list_mode_banned),
                    )
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .background(ElementTheme.colors.bgCanvasDefault)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        for ((index, title) in segmentedButtonTitles.withIndex()) {
                            SegmentedButton(
                                index = index,
                                count = segmentedButtonTitles.size,
                                selected = selectedSection.ordinal == index,
                                onClick = { onSelectedSectionChange(SelectedSection.entries[index]) },
                                text = title,
                            )
                        }
                    }
                }
                // AGENT-PLATFORM: no bar; the first read draws placeholder rows, a later one keeps the rows (W10 § 1 rule 3)
            }
        }
        when (roomMembersData) {
            // AGENT-PLATFORM: an error state with Retry instead of the raw error (1.0.3 B14)
            is AsyncData.Failure -> item { MembersLoadFailed(onRetry = onRetry) }
            is AsyncData.Loading,
            is AsyncData.Success -> {
                // AGENT-PLATFORM: rows of the members' shape while the first read is on its way
                val roomMembers = roomMembersData.dataOrNull() ?: return@LazyColumn item { MemberRowPlaceholders() }
                if (roomMembers.isEmpty(selectedSection)) {
                    emptySearchItem(searchQuery)
                } else {
                    memberItems(
                        roomMembers = roomMembers,
                        selectedSection = selectedSection,
                        onSelectUser = onSelectUser,
                        presences = presences, // AGENT-PLATFORM
                    )
                }
            }
            AsyncData.Uninitialized -> Unit
        }
    }
}

private fun LazyListScope.memberItems(
    roomMembers: RoomMembers,
    selectedSection: SelectedSection,
    onSelectUser: (RoomMember) -> Unit,
    presences: ImmutableMap<UserId, Presence>, // AGENT-PLATFORM
) {
    when (selectedSection) {
        SelectedSection.MEMBERS -> {
            if (roomMembers.invited.isNotEmpty()) {
                roomMemberListSectionHeader(
                    text = {
                        val memberCount = roomMembers.invited.count()
                        pluralStringResource(id = R.plurals.screen_room_member_list_pending_header_title, memberCount, memberCount)
                    },
                )
                roomMemberListSectionItems(
                    members = roomMembers.invited,
                    onMemberSelected = { onSelectUser(it) },
                    presences = null, // AGENT-PLATFORM: an invited member keeps the handle, as iOS shows presence for joined members only
                )
            }
            if (roomMembers.joined.isNotEmpty()) {
                roomMemberListSectionHeader(
                    text = {
                        val memberCount = roomMembers.joined.count()
                        pluralStringResource(id = R.plurals.screen_room_member_list_header_title, count = memberCount, memberCount)
                    },
                )
                roomMemberListSectionItems(
                    members = roomMembers.joined,
                    onMemberSelected = { onSelectUser(it) },
                    presences = presences, // AGENT-PLATFORM
                )
            }
        }
        SelectedSection.BANNED -> {
            if (roomMembers.banned.isNotEmpty()) {
                roomMemberListSectionHeader(
                    text = {
                        val memberCount = roomMembers.banned.count()
                        pluralStringResource(id = R.plurals.screen_room_member_list_banned_header_title, memberCount, memberCount)
                    },
                    isCritical = true,
                )
                roomMemberListSectionItems(
                    members = roomMembers.banned,
                    onMemberSelected = { onSelectUser(it) },
                    presences = null, // AGENT-PLATFORM: a banned member keeps the handle
                )
            }
        }
    }
}

// AGENT-PLATFORM: Element's raw error row (failureItem) gave way to MembersLoadFailed

private fun LazyListScope.roomMemberListSectionHeader(
    text: @Composable (() -> String),
    modifier: Modifier = Modifier,
    isCritical: Boolean = false,
) {
    item {
        Text(
            modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            text = text(),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = if (isCritical) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
        )
    }
}

private fun LazyListScope.roomMemberListSectionItems(
    members: ImmutableList<RoomMemberWithIdentityState>?,
    onMemberSelected: (RoomMember) -> Unit,
    presences: ImmutableMap<UserId, Presence>?, // AGENT-PLATFORM: null where a row shows no presence
) {
    // AGENT-PLATFORM: keyed, so the rows on the screen can be told; invited and banned members' rows say no presence and ask for none
    items(members.orEmpty(), key = { memberKey(it.roomMember.userId, showsPresence = presences != null) }) { matrixUser ->
        RoomMemberListItem(
            modifier = Modifier.fillMaxWidth(),
            roomMemberWithIdentity = matrixUser,
            onClick = { onMemberSelected(matrixUser.roomMember) },
            presence = presences?.get(matrixUser.roomMember.userId), // AGENT-PLATFORM
        )
    }
}

private fun LazyListScope.emptySearchItem(searchQuery: String) {
    item {
        IconTitleSubtitleMolecule(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 32.dp),
            iconStyle = BigIcon.Style.Default(
                vectorIcon = CompoundIcons.Search(),
                contentDescription = null,
            ),
            title = stringResource(R.string.screen_room_member_list_empty_search_title, searchQuery),
            subTitle = stringResource(R.string.screen_room_member_list_empty_search_subtitle),
        )
    }
}

@Composable
private fun RoomMemberListItem(
    roomMemberWithIdentity: RoomMemberWithIdentityState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    presence: Presence? = null, // AGENT-PLATFORM
) {
    val member = roomMemberWithIdentity.roomMember
    // AGENT-PLATFORM: one profile for the row and what TalkBack hears; a banned member's is the Matrix ID only (toMatrixUser)
    val matrixUser = member.toMatrixUser()
    val roleText = when (member.role) {
        RoomMember.Role.Admin -> stringResource(R.string.screen_room_member_list_role_administrator)
        RoomMember.Role.Moderator -> stringResource(R.string.screen_room_member_list_role_moderator)
        is RoomMember.Role.Owner -> stringResource(R.string.screen_room_member_list_role_owner)
        RoomMember.Role.User -> null
    }

    MatrixUserRow(
        modifier = modifier.clickable(onClick = onClick),
        matrixUser = matrixUser, // AGENT-PLATFORM
        avatarSize = AvatarSize.UserListItem,
        // AGENT-PLATFORM: their presence in the handle's place, as iOS's rows; the handle when there's nothing to say (W10 § 7.2)
        presenceLine = presenceWords(presence),
        isOnline = presence?.isOnline == true,
        trailingContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (roomMemberWithIdentity.identityState) {
                    IdentityState.Verified -> {
                        Icon(
                            modifier = Modifier.size(20.dp),
                            imageVector = CompoundIcons.Verified(),
                            contentDescription = stringResource(CommonStrings.common_verified),
                            tint = ElementTheme.colors.iconSuccessPrimary
                        )
                    }
                    IdentityState.VerificationViolation -> {
                        Icon(
                            modifier = Modifier.size(20.dp),
                            imageVector = CompoundIcons.ErrorSolid(),
                            contentDescription = stringResource(
                                CommonStrings.crypto_identity_change_profile_pin_violation,
                                // AGENT-PLATFORM: not getBestName(), which said a banned member's hidden name
                                matrixUser.getBestName()
                            ),
                            tint = ElementTheme.colors.iconCriticalPrimary
                        )
                    }
                    IdentityState.Pinned,
                    IdentityState.PinViolation,
                    null -> Unit
                }

                roleText?.let {
                    Text(
                        text = it,
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }

                if (roomMemberWithIdentity.isInCall) {
                    Icon(
                        modifier = Modifier.size(20.dp),
                        imageVector = CompoundIcons.VideoCallSolid(),
                        contentDescription = stringResource(CommonStrings.action_video_call),
                        tint = ElementTheme.colors.iconSuccessPrimary
                    )
                }
            }
        }
    )
}

@Composable
private fun RoomMemberListTopBar(
    canInvite: Boolean,
    onBackClick: () -> Unit,
    onInviteClick: () -> Unit,
) {
    TopAppBar(
        titleStr = stringResource(CommonStrings.common_people),
        navigationIcon = { BackButton(onClick = onBackClick) },
        actions = {
            if (canInvite) {
                TextButton(
                    text = stringResource(CommonStrings.action_invite),
                    onClick = onInviteClick,
                )
            }
        }
    )
}

@PreviewsDayNight
@Composable
internal fun RoomMemberListViewPreview(@PreviewParameter(RoomMemberListStatePreviewParam::class) state: RoomMemberListState) = ElementPreview {
    RoomMemberListView(
        state = state,
        navigator = object : RoomMemberListNavigator {
            override fun exitRoomMemberList() {}
            override fun openRoomMemberDetails(roomMemberId: UserId) {}
            override fun openInviteMembers() {}
        },
    )
}
