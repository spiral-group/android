/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomdetails.impl.R
import io.element.android.features.roomdetails.impl.RoomDetailsAction
import io.element.android.features.roomdetails.impl.RoomDetailsEvent
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.RoomTopicState
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.features.userprofile.shared.blockuser.BlockUserDialogs
import io.element.android.features.userprofile.shared.blockuser.BlockUserPlaceholder
import io.element.android.features.userprofile.shared.blockuser.BlockUserSection
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.ClickableLinkText
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.avatar.avatarShape
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.spiral.ReservedSlot
import io.element.android.libraries.designsystem.spiral.SpiralActionButton
import io.element.android.libraries.designsystem.spiral.SpiralActionRow
import io.element.android.libraries.designsystem.spiral.SpiralActionRowScope
import io.element.android.libraries.designsystem.spiral.avatarRipple
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.matrix.ui.model.toText
import io.element.android.libraries.matrix.ui.spiral.presenceLine
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import androidx.compose.ui.platform.testTag as tag

/** An own agent's page that its chat's details open (W10 § 7.2). */
enum class OwnAgentPage { Agent, Activity, Usage, Chats }

/** A slot's candidate that draws nothing. */
private val Nothing: @Composable () -> Unit = {}

/** Test tags of the rows whose place is promised from the first frame. */
object SpiralRoomDetailsTags {
    const val ACTIONS = "spiral_room_details-actions"
    const val INFO = "spiral_room_details-info"
    const val NOTIFICATIONS = "spiral_room_details-notifications"
    const val SECURITY = "spiral_room_details-security"
    const val END = "spiral_room_details-end"
    const val MEMBERS = "spiral_room_details-members"
    const val AGENTS = "spiral_room_details-agents"
    fun action(action: RoomAction) = "spiral_room_details-action-${action.name}"
}

/**
 * Room details (A16-2, W10 § 7.2) in Element's layout and Spiral's look: the hero, one row of round actions, then the chat's rows by
 * section, the security facts as quiet rows, and the red rows. Every row that waits on a read keeps its place from the first frame.
 */
@Composable
fun SpiralRoomDetailsView(
    state: SpiralRoomDetailsState,
    goBack: () -> Unit,
    onActionClick: (RoomDetailsAction) -> Unit,
    onShareRoom: (() -> Unit)?,
    openRoomMemberList: () -> Unit,
    openRoomNotificationSettings: () -> Unit,
    invitePeople: () -> Unit,
    openAvatarPreview: (name: String, url: String) -> Unit,
    openPollHistory: () -> Unit,
    openMediaGallery: () -> Unit,
    openAdminSettings: () -> Unit,
    onJoinCallClick: (CallIntent) -> Unit,
    onPinnedMessagesClick: () -> Unit,
    onThreadsClick: () -> Unit,
    onSecurityAndPrivacyClick: () -> Unit,
    onProfileClick: (UserId) -> Unit,
    onReportRoomClick: () -> Unit,
    onOwnAgentClick: (AgentId, OwnAgentPage) -> Unit,
    onAgentsClick: () -> Unit,
    modifier: Modifier = Modifier,
    leaveRoomView: @Composable () -> Unit,
) {
    val details = state.details
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = details.snackbarMessage)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { },
                navigationIcon = { BackButton(onClick = goBack) },
                actions = {
                    if (details.canEdit) {
                        IconButton(onClick = { onActionClick(RoomDetailsAction.Edit) }) {
                            Icon(CompoundIcons.Edit(), stringResource(CommonStrings.action_edit))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        // The rows scroll above the navigation bar, as the agent page's: running on behind it, a row half under the bar counts as
        // on screen, so TalkBack's first scroll is one Compose doesn't report and TalkBack goes back to the top (walk, 2026-12-05)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            leaveRoomView()
            Hero(details, state.peopleCount, state.presence, state.hasPresenceLine, openAvatarPreview)
            Spacer(Modifier.height(32.dp))
            ActionRow(state, onShareRoom, invitePeople, onJoinCallClick, onOwnAgentClick)
            Spacer(Modifier.height(12.dp))
            // Until the rows a right decides are known, none is drawn: nothing above moves when they come
            if (state.showsBody) {
                Body(
                    state = state,
                    onActionClick = onActionClick,
                    openRoomMemberList = openRoomMemberList,
                    openRoomNotificationSettings = openRoomNotificationSettings,
                    openPollHistory = openPollHistory,
                    openMediaGallery = openMediaGallery,
                    openAdminSettings = openAdminSettings,
                    onPinnedMessagesClick = onPinnedMessagesClick,
                    onThreadsClick = onThreadsClick,
                    onSecurityAndPrivacyClick = onSecurityAndPrivacyClick,
                    onProfileClick = onProfileClick,
                    onReportRoomClick = onReportRoomClick,
                    onOwnAgentClick = onOwnAgentClick,
                    onAgentsClick = onAgentsClick,
                )
            }
        }
    }
}

@Composable
private fun Body(
    state: SpiralRoomDetailsState,
    onActionClick: (RoomDetailsAction) -> Unit,
    openRoomMemberList: () -> Unit,
    openRoomNotificationSettings: () -> Unit,
    openPollHistory: () -> Unit,
    openMediaGallery: () -> Unit,
    openAdminSettings: () -> Unit,
    onPinnedMessagesClick: () -> Unit,
    onThreadsClick: () -> Unit,
    onSecurityAndPrivacyClick: () -> Unit,
    onProfileClick: (UserId) -> Unit,
    onReportRoomClick: () -> Unit,
    onOwnAgentClick: (AgentId, OwnAgentPage) -> Unit,
    onAgentsClick: () -> Unit,
) {
    val details = state.details
    Column {
        BodyRows(
            state,
            details,
            onActionClick,
            openRoomMemberList,
            openRoomNotificationSettings,
            openPollHistory,
            openMediaGallery,
            openAdminSettings,
            onPinnedMessagesClick,
            onThreadsClick,
            onSecurityAndPrivacyClick,
            onProfileClick,
            onReportRoomClick,
            onOwnAgentClick,
            onAgentsClick,
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun ColumnScope.BodyRows(
    state: SpiralRoomDetailsState,
    details: RoomDetailsState,
    onActionClick: (RoomDetailsAction) -> Unit,
    openRoomMemberList: () -> Unit,
    openRoomNotificationSettings: () -> Unit,
    openPollHistory: () -> Unit,
    openMediaGallery: () -> Unit,
    openAdminSettings: () -> Unit,
    onPinnedMessagesClick: () -> Unit,
    onThreadsClick: () -> Unit,
    onSecurityAndPrivacyClick: () -> Unit,
    onProfileClick: (UserId) -> Unit,
    onReportRoomClick: () -> Unit,
    onOwnAgentClick: (AgentId, OwnAgentPage) -> Unit,
    onAgentsClick: () -> Unit,
) {
    // What the page knew when its rows were first drawn: a slot that was still unknown then keeps the larger of its possible heights
    val first = remember { state }
    val rightsUnknown = !first.details.arePermissionsKnown
    val ownAgentSection: @Composable () -> Unit = {
        val own = state.ownAgent as? OwnAgentSlot.Own
        OwnAgentSection(onClick = own?.let { { page -> onOwnAgentClick(it.agentId, page) } })
    }
    val infoSection: @Composable () -> Unit = { InfoSection(details, onActionClick) }
    ReservedSlot(
        candidates = buildList<@Composable () -> Unit> {
            add(if (state.ownAgent == OwnAgentSlot.None) infoSection else ownAgentSection)
            if (first.ownAgent == OwnAgentSlot.Reading) {
                add(ownAgentSection)
                add(infoSection)
            }
            if (rightsUnknown && !details.isDm && details.roomTopic !is RoomTopicState.ExistingTopic) {
                add { InfoSection(details.copy(roomTopic = RoomTopicState.CanAddTopic), onActionClick) }
            }
        }.toImmutableList(),
        modifier = Modifier.tag(SpiralRoomDetailsTags.INFO),
    )
    PreferenceCategory {
        MediaGalleryItem(onClick = openMediaGallery)
        PinnedMessagesItem(pinnedMessagesCount = details.pinnedMessagesCount, onPinnedMessagesClick = onPinnedMessagesClick)
        PollsItem(openPollHistory = openPollHistory)
        ThreadsItem(onClick = onThreadsClick)
    }
    if (!details.isDm) {
        PreferenceCategory(modifier = Modifier.tag(SpiralRoomDetailsTags.MEMBERS)) {
            MembersItem(
                memberCount = state.peopleCount,
                hasVerificationViolations = details.hasMemberVerificationViolations,
                openRoomMemberList = openRoomMemberList,
            )
            AgentsItem(agentsCount = state.agentsCount, onClick = onAgentsClick)
            val roles: @Composable () -> Unit = {
                ListItem(
                    content = { Text(stringResource(R.string.screen_room_details_roles_and_permissions)) },
                    leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Admin())),
                    onClick = openAdminSettings,
                )
            }
            ReservedSlot(
                buildList<@Composable () -> Unit> {
                    add(if (details.displayRolesAndPermissionsSettings) roles else Nothing)
                    if (rightsUnknown) add(roles)
                }.toImmutableList()
            )
        }
    }
    PreferenceCategory(modifier = Modifier.tag(SpiralRoomDetailsTags.NOTIFICATIONS)) {
        if (details.isDm) {
            val profile = details.dmOtherMemberDetailsState
            ProfileItem(
                verificationState = profile?.verificationState ?: UserProfileVerificationState.UNKNOWN,
                onClick = { profile?.let { onProfileClick(it.userId) } },
                enabled = profile != null,
            )
        }
        NotificationItem(
            isDefaultMode = details.roomNotificationSettings?.isDefault,
            openRoomNotificationSettings = openRoomNotificationSettings,
        )
    }
    SecuritySection(state, first, rightsUnknown, onSecurityAndPrivacyClick)
    EndSection(state, onReportRoomClick)
    if (state.showsDebugInfo) {
        DebugInfoSection(
            roomId = details.roomId,
            roomVersion = details.roomVersion,
            onCopyRoomIdClick = { details.eventSink(RoomDetailsEvent.CopyRoomId) },
        )
    }
}

@Composable
private fun Hero(
    details: RoomDetailsState,
    peopleCount: Long?,
    presence: Presence?,
    hasPresenceLine: Boolean,
    openAvatarPreview: (name: String, url: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val dmMember = (details.roomType as? RoomDetailsType.Dm)?.otherMember
        val avatarUrl = dmMember?.avatarUrl ?: details.roomAvatarUrl
        val avatarType = AvatarType.Room(
            isDm = details.isDm,
            heroes = (dmMember?.let { listOf(it.getAvatarData(AvatarSize.RoomDetailsHeader)) }
                ?: details.heroes.map { it.getAvatarData(size = AvatarSize.RoomDetailsHeader) }).toImmutableList(),
            isTombstoned = details.isTombstoned,
        )
        Avatar(
            avatarData = AvatarData(dmMember?.userId?.value ?: details.roomId.value, details.roomName, avatarUrl, AvatarSize.RoomDetailsHeader),
            avatarType = avatarType,
            contentDescription = stringResource(CommonStrings.a11y_room_avatar),
            modifier = Modifier
                .clickable(
                    interactionSource = null,
                    indication = avatarRipple(AvatarSize.RoomDetailsHeader, avatarType.avatarShape(AvatarSize.RoomDetailsHeader.dp)),
                    enabled = avatarUrl != null,
                    onClickLabel = stringResource(CommonStrings.action_view),
                ) {
                    avatarUrl?.let { openAvatarPreview(details.roomName, it) }
                }
                .testTag(TestTags.roomDetailAvatar)
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = details.roomName,
            modifier = Modifier.semantics { heading() },
            style = ElementTheme.typography.fontHeadingLgBold,
            textAlign = TextAlign.Center,
        )
        val subtitle = heroSubtitle(details, peopleCount)
        if (subtitle != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = subtitle,
                // The empty line holding the count's place says nothing
                modifier = if (subtitle.isBlank()) Modifier.clearAndSetSemantics {} else Modifier,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (details.isDm) HeroPresence(hasPresenceLine, presence)
        // The person's status, as their profile shows it (iOS 1.0.4): the emoji leads the first line when the text wraps
        dmMember?.displayedStatus?.let { status ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = status.toText(),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * A group's count of people, its agents left out; until its members are read, an empty line in its place. An agent's role, which its id
 * says from the first frame; nothing for a person, whose presence is the next line.
 */
@Composable
private fun heroSubtitle(details: RoomDetailsState, peopleCount: Long?): String? {
    if (!details.isDm) {
        return peopleCount?.let { pluralStringResource(CommonPlurals.common_member_count, it.toInt(), it.toInt()) } ?: " "
    }
    return when (details.dmOther()?.let { SpiralAgentId.kind(it.value) }) {
        SpiralAgentId.Kind.Assistant -> stringResource(SpiralStrings.screen_profile_agent_kind_assistant)
        SpiralAgentId.Kind.Agent -> stringResource(SpiralStrings.screen_profile_agent_kind_agent)
        null -> null
    }
}

/** A direct chat's other side: its member once read, its one hero before. */
private fun RoomDetailsState.dmOther(): UserId? = (roomType as? RoomDetailsType.Dm)?.otherMember?.userId ?: heroes.singleOrNull()?.userId

/**
 * A direct chat's other side's presence, under the name, or an agent's under its role (W10 § 7.1, § 7.5): «online», «last seen …», an owner's
 * paused agent «Paused». Until it is known, a blank line holds its place, so the actions below don't move when it comes.
 */
@Composable
private fun HeroPresence(hasPresenceLine: Boolean, presence: Presence?) {
    val line = presenceLine(hasPresenceLine, presence) ?: return
    Text(
        text = line,
        // The blank line holding the presence's place says nothing
        modifier = Modifier
            .padding(top = 4.dp)
            .then(if (line.isBlank()) Modifier.clearAndSetSemantics {} else Modifier),
        style = ElementTheme.typography.fontBodyLgRegular,
        // «online» as iOS's hero has it; the rest secondary
        color = if (presence?.isOnline == true) ElementTheme.colors.textPrimary else ElementTheme.colors.textSecondary,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ActionRow(
    state: SpiralRoomDetailsState,
    onShareRoom: (() -> Unit)?,
    invitePeople: () -> Unit,
    onCall: (CallIntent) -> Unit,
    onOwnAgentClick: (AgentId, OwnAgentPage) -> Unit,
) {
    val details = state.details
    val sound = soundTitles(state.isAgentChat)
    // A long title takes room from a short one, and steps down rather than break inside a word («Налаштування»)
    // Each action's titles, the one it shows first: what the row measures and what the buttons draw are one list
    val actions = state.actions.map { it to actionTitles(it, sound) }
    SpiralActionRow(
        titles = actions.map { it.second }.toImmutableList(),
        modifier = Modifier
            .fillMaxWidth()
            // Five actions (a call possible, in a group) fit a phone's width only without the page's margin
            .padding(horizontal = 4.dp)
            .tag(SpiralRoomDetailsTags.ACTIONS),
    ) {
        actions.forEach { (action, titles) ->
            val slot = Modifier.tag(SpiralRoomDetailsTags.action(action))
            val title = titles.first()
            val otherTitles = titles.drop(1).toImmutableList()
            when (action) {
                RoomAction.Join -> {
                    val call = details.roomCallState as? RoomCallState.OnGoing
                    SpiralActionButton(
                        title = title,
                        imageVector = if (call?.isAudioCall == true) CompoundIcons.VoiceCall() else CompoundIcons.VideoCall(),
                        onClick = { onCall(if (call?.isAudioCall == true) CallIntent.AUDIO else CallIntent.VIDEO) },
                        enabled = call?.canJoinCall == true,
                        modifier = slot,
                    )
                }
                RoomAction.Call, RoomAction.CallWaiting -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.VoiceCall(),
                    onClick = { onCall(CallIntent.AUDIO) },
                    enabled = action == RoomAction.Call,
                    modifier = slot,
                )
                RoomAction.Video, RoomAction.VideoWaiting -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.VideoCall(),
                    onClick = { onCall(CallIntent.VIDEO) },
                    enabled = action == RoomAction.Video,
                    modifier = slot,
                )
                RoomAction.JoinWaiting -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.VideoCall(),
                    onClick = {},
                    enabled = false,
                    modifier = slot,
                )
                RoomAction.MuteWaiting, RoomAction.Mute -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.Notifications(),
                    onClick = { details.eventSink(RoomDetailsEvent.MuteNotification) },
                    enabled = action == RoomAction.Mute,
                    otherTitles = otherTitles,
                    modifier = slot,
                )
                RoomAction.Unmute -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.NotificationsOff(),
                    onClick = { details.eventSink(RoomDetailsEvent.UnmuteNotification) },
                    otherTitles = otherTitles,
                    modifier = slot,
                )
                RoomAction.Placeholder -> PlaceholderAction(titles, slot)
                RoomAction.AgentSettings -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.Settings(),
                    onClick = { (state.ownAgent as? OwnAgentSlot.Own)?.let { onOwnAgentClick(it.agentId, OwnAgentPage.Agent) } },
                    otherTitles = otherTitles,
                    modifier = slot,
                )
                RoomAction.Invite -> SpiralActionButton(
                    title = title,
                    imageVector = CompoundIcons.UserAdd(),
                    onClick = invitePeople,
                    enabled = details.canInvite,
                    modifier = slot,
                )
                RoomAction.More -> MoreAction(title, state, onShareRoom, slot)
            }
        }
    }
}

/**
 * What the sound slot can show while the page is open: Mute and Unmute, and in a chat with an agent its Settings, which the owner's read
 * decides. Each of them keeps the room of all, so that the row neither reflows nor changes height when a read or a tap changes it: the
 * row gives a title the width of its longest word, which differs between them (Ukrainian «Налаштування», «Вимкнути звук»).
 */
@Composable
private fun soundTitles(isAgentChat: Boolean): ImmutableList<String> = listOfNotNull(
    stringResource(CommonStrings.common_settings).takeIf { isAgentChat },
    stringResource(CommonStrings.common_mute),
    stringResource(CommonStrings.common_unmute),
).toImmutableList()

/** What an action of the row shows first, then what it can change to: the row sizes the action and the titles by them. */
@Composable
private fun actionTitles(action: RoomAction, sound: ImmutableList<String>): ImmutableList<String> = when (action) {
    RoomAction.Join, RoomAction.JoinWaiting -> persistentListOf(stringResource(CommonStrings.action_join))
    RoomAction.Call, RoomAction.CallWaiting -> persistentListOf(stringResource(SpiralStrings.screen_profile_action_call))
    RoomAction.Video, RoomAction.VideoWaiting -> persistentListOf(stringResource(CommonStrings.common_video))
    RoomAction.MuteWaiting, RoomAction.Mute -> stringResource(CommonStrings.common_mute).let { (listOf(it) + sound.others(it)).toImmutableList() }
    RoomAction.Unmute -> stringResource(CommonStrings.common_unmute).let { (listOf(it) + sound.others(it)).toImmutableList() }
    RoomAction.Placeholder -> sound
    RoomAction.AgentSettings -> stringResource(CommonStrings.common_settings).let { (listOf(it) + sound.others(it)).toImmutableList() }
    RoomAction.Invite -> persistentListOf(stringResource(CommonStrings.action_invite))
    RoomAction.More -> persistentListOf(stringResource(SpiralStrings.screen_profile_action_more))
}

private fun ImmutableList<String>.others(title: String): ImmutableList<String> = filterNot { it == title }.toImmutableList()

/** The sound slot while the agent's owner is read: the room of what it can become, quiet, said as loading. */
@Composable
private fun SpiralActionRowScope.PlaceholderAction(titles: ImmutableList<String>, modifier: Modifier = Modifier) {
    val loading = stringResource(CommonStrings.common_loading)
    Box(modifier = modifier.semantics(mergeDescendants = true) { contentDescription = loading }) {
        SpiralActionButton(
            title = titles.first(),
            imageVector = CompoundIcons.Notifications(),
            onClick = {},
            enabled = false,
            otherTitles = titles.drop(1).toImmutableList(),
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
        )
        // The button it stands for sizes the slot, the atoms never: the row gives a slot its title's width
        Column(modifier = Modifier.matchParentSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            PlaceholderAtom(width = 24.dp, height = 24.dp)
            Spacer(modifier = Modifier.height(14.dp))
            PlaceholderAtom(width = 40.dp, height = 14.dp)
        }
    }
}

@Composable
private fun SpiralActionRowScope.MoreAction(
    title: String,
    state: SpiralRoomDetailsState,
    onShareRoom: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val details = state.details
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        SpiralActionButton(
            title = title,
            imageVector = CompoundIcons.OverflowHorizontal(),
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val ownAgent = state.ownAgent as? OwnAgentSlot.Own
            if (ownAgent != null) {
                DropdownMenuItem(
                    text = { Text(ownAgent.userId.value, style = LocalTextStyle.current.forMatrixId()) },
                    leadingIcon = { Icon(CompoundIcons.Copy(), null) },
                    onClick = {
                        expanded = false
                        details.eventSink(RoomDetailsEvent.CopyToClipboard(ownAgent.userId.value))
                    },
                )
                val isMuted = details.roomNotificationSettings?.mode == RoomNotificationMode.MUTE
                DropdownMenuItem(
                    text = { Text(stringResource(if (isMuted) CommonStrings.common_unmute else CommonStrings.common_mute)) },
                    leadingIcon = { Icon(if (isMuted) CompoundIcons.NotificationsOff() else CompoundIcons.Notifications(), null) },
                    enabled = state.isNotificationModeKnown,
                    onClick = {
                        expanded = false
                        details.eventSink(if (isMuted) RoomDetailsEvent.UnmuteNotification else RoomDetailsEvent.MuteNotification)
                    },
                )
            }
            if (onShareRoom != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(CommonStrings.action_share)) },
                    leadingIcon = { Icon(CompoundIcons.ShareAndroid(), null) },
                    onClick = {
                        expanded = false
                        onShareRoom()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(if (details.isFavorite) CommonStrings.common_favourited else CommonStrings.common_favourite)) },
                leadingIcon = { Icon(if (details.isFavorite) CompoundIcons.FavouriteSolid() else CompoundIcons.Favourite(), null) },
                onClick = {
                    expanded = false
                    details.eventSink(RoomDetailsEvent.SetFavorite(!details.isFavorite))
                },
            )
        }
    }
}

/** The own agent's rows in the info card's place: what it did, what it may spend, and its chats. Without [onClick], their placeholders. */
@Composable
private fun OwnAgentSection(onClick: ((OwnAgentPage) -> Unit)?) {
    PreferenceCategory {
        OwnAgentRow(SpiralStrings.screen_agent_activity_title, CompoundIcons.History(), onClick?.let { { it(OwnAgentPage.Activity) } })
        OwnAgentRow(SpiralStrings.screen_agent_usage_title, CompoundIcons.Chart(), onClick?.let { { it(OwnAgentPage.Usage) } })
        OwnAgentRow(SpiralStrings.screen_agent_detail_chats_section, CompoundIcons.Chat(), onClick?.let { { it(OwnAgentPage.Chats) } })
    }
}

@Composable
private fun OwnAgentRow(title: Int, icon: ImageVector, onClick: (() -> Unit)?) {
    if (onClick == null) {
        PlaceholderRow()
    } else {
        ListItem(
            content = { Text(stringResource(title)) },
            leadingContent = ListItemContent.Icon(IconSource.Vector(icon)),
            onClick = onClick,
        )
    }
}

/** A row's size, quiet, said as loading. */
@Composable
private fun PlaceholderRow() {
    val loading = stringResource(CommonStrings.common_loading)
    ListItem(
        modifier = Modifier.clearAndSetSemantics { contentDescription = loading },
        content = {
            Box(contentAlignment = Alignment.CenterStart) {
                Text(" ", modifier = Modifier.alpha(0f))
                PlaceholderAtom(width = 140.dp, height = 16.dp)
            }
        },
        leadingContent = ListItemContent.Custom { PlaceholderAtom(width = 24.dp, height = 24.dp) },
    )
}

/**
 * The address or the other person's handle, then the topic (3 lines, a tap shows it all), or «Add topic» for who may. A one-to-one
 * chat's handle comes from its heroes before its member is read, so the card has its size from the start.
 */
@Composable
private fun InfoSection(details: RoomDetailsState, onActionClick: (RoomDetailsAction) -> Unit) {
    val handle = when (val type = details.roomType) {
        is RoomDetailsType.Dm -> type.otherMember.userId.value
        RoomDetailsType.Room -> if (details.isDm) details.heroes.singleOrNull()?.userId?.value else null
    }
    val address = details.roomAlias?.value.takeIf { !details.isDm }
    val topic = details.roomTopic
    val hasHandleRow = details.isDm || address != null
    if (!hasHandleRow && topic is RoomTopicState.Hidden) return
    PreferenceCategory {
        if (hasHandleRow) {
            CaptionRow(
                caption = stringResource(if (details.isDm) CommonStrings.common_username else CommonStrings.a11y_address),
                value = if (details.isDm) handle else address,
                onCopy = { value -> details.eventSink(RoomDetailsEvent.CopyToClipboard(value)) },
            )
        }
        when (topic) {
            is RoomTopicState.ExistingTopic -> TopicRow(topic.topic)
            RoomTopicState.CanAddTopic -> ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Plus())),
                content = { Text(stringResource(R.string.screen_room_details_add_topic_title)) },
                onClick = { onActionClick(RoomDetailsAction.AddTopic) },
            )
            RoomTopicState.Hidden -> Unit
        }
    }
}

/** A caption over its value, selectable; a tap copies it. `null` value: a placeholder of the value's line. */
@Composable
private fun CaptionRow(caption: String, value: String?, onCopy: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = value != null) { value?.let(onCopy) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(caption, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
        Spacer(Modifier.height(2.dp))
        if (value != null) {
            SelectionContainer {
                Text(value, style = ElementTheme.typography.fontBodyLgRegular, color = ElementTheme.colors.textPrimary)
            }
        } else {
            Box(contentAlignment = Alignment.CenterStart) {
                Text(" ", style = ElementTheme.typography.fontBodyLgRegular, modifier = Modifier.alpha(0f).clearAndSetSemantics {})
                PlaceholderAtom(width = 160.dp, height = 16.dp)
            }
        }
    }
}

@Composable
private fun TopicRow(topic: String) {
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(CommonStrings.common_topic)) { isExpanded = !isExpanded }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(stringResource(CommonStrings.common_topic), style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
        Spacer(Modifier.height(2.dp))
        if (isExpanded) {
            ClickableLinkText(
                text = topic,
                interactionSource = remember { MutableInteractionSource() },
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textPrimary,
                onClick = { isExpanded = false },
            )
        } else {
            Text(
                text = topic,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The security facts, each row in its own slot: while encryption was still unknown on the first frame, its row keeps the encrypted
 * row's two lines and the history row its place, so that the public row and Security & privacy never move.
 */
@Composable
private fun SecuritySection(
    state: SpiralRoomDetailsState,
    first: SpiralRoomDetailsState,
    rightsUnknown: Boolean,
    onSecurityAndPrivacyClick: () -> Unit,
) {
    val details = state.details
    val facts = state.securityFacts
    val encryptionUnknown = SecurityFact.EncryptionWaiting in first.securityFacts
    val encryptionFacts = setOf(SecurityFact.EncryptionWaiting, SecurityFact.Encrypted, SecurityFact.NotEncrypted)
    val historyFacts = setOf(SecurityFact.HistoryHidden, SecurityFact.HistoryShared, SecurityFact.HistoryWorldReadable)
    // The history fact an encrypted answer would bring
    val possibleHistory = securityFacts(true, details.isPublic, details.isDm, details.roomHistoryVisibility).firstOrNull { it in historyFacts }
    PreferenceCategory(title = stringResource(CommonStrings.common_security), modifier = Modifier.tag(SpiralRoomDetailsTags.SECURITY)) {
        ReservedSlot(
            buildList<@Composable () -> Unit> {
                add { facts.firstOrNull { it in encryptionFacts }?.let { SecurityFactRow(it) } }
                if (encryptionUnknown) {
                    add { SecurityFactRow(SecurityFact.Encrypted) }
                    add { SecurityFactRow(SecurityFact.NotEncrypted) }
                }
            }.toImmutableList()
        )
        if (SecurityFact.Public in facts) SecurityFactRow(SecurityFact.Public)
        ReservedSlot(
            buildList<@Composable () -> Unit> {
                add { facts.firstOrNull { it in historyFacts }?.let { SecurityFactRow(it) } }
                if (encryptionUnknown && possibleHistory != null) add { SecurityFactRow(possibleHistory) }
            }.toImmutableList()
        )
        val settings: @Composable () -> Unit = { SecurityAndPrivacyItem(onClick = onSecurityAndPrivacyClick) }
        ReservedSlot(
            buildList<@Composable () -> Unit> {
                add(if (details.canShowSecurityAndPrivacy && !details.isDm) settings else Nothing)
                if (rightsUnknown && !details.isDm) add(settings)
            }.toImmutableList()
        )
    }
}

@Composable
private fun SecurityFactRow(fact: SecurityFact) {
    if (fact == SecurityFact.EncryptionWaiting) {
        // The encrypted row's two lines, quiet: the likelier answer, so that the rest stays put
        val loading = stringResource(CommonStrings.common_loading)
        ListItem(
            modifier = Modifier.clearAndSetSemantics { contentDescription = loading },
            leadingContent = ListItemContent.Custom { PlaceholderAtom(width = 24.dp, height = 24.dp) },
            content = { Text(stringResource(R.string.screen_room_details_encryption_enabled_title), modifier = Modifier.alpha(0f)) },
            supportingContent = { Text(stringResource(R.string.screen_room_details_encryption_enabled_subtitle), modifier = Modifier.alpha(0f)) },
        )
        return
    }
    val (icon, title) = when (fact) {
        SecurityFact.Encrypted -> CompoundIcons.Lock() to R.string.screen_room_details_encryption_enabled_title
        SecurityFact.NotEncrypted -> CompoundIcons.LockOff() to R.string.screen_room_details_badge_not_encrypted
        SecurityFact.Public -> CompoundIcons.Public() to R.string.screen_room_details_badge_public
        SecurityFact.HistoryHidden -> CompoundIcons.VisibilityOff() to R.string.crypto_history_sharing_room_info_hidden_badge_content
        SecurityFact.HistoryShared -> CompoundIcons.History() to R.string.crypto_history_sharing_room_info_shared_badge_content
        SecurityFact.HistoryWorldReadable -> CompoundIcons.UserProfileSolid() to R.string.crypto_history_sharing_room_info_world_readable_badge_content
        SecurityFact.EncryptionWaiting -> error("drawn above")
    }
    ListItem(
        leadingContent = ListItemContent.Icon(IconSource.Vector(icon)),
        content = { Text(stringResource(title)) },
        supportingContent = if (fact == SecurityFact.Encrypted) {
            { Text(stringResource(R.string.screen_room_details_encryption_enabled_subtitle)) }
        } else {
            null
        },
    )
}

@Composable
private fun EndSection(state: SpiralRoomDetailsState, onReportRoomClick: () -> Unit) {
    val end = state.end
    val details = state.details
    // A row still waiting when the page was first drawn keeps a row's height whatever its answer; once none of them is there, the
    // section goes: it is the page's last, so nothing moves
    val first = remember { state.end }
    if (end == RoomEnd(EndRow.Hidden, EndRow.Hidden, EndRow.Hidden)) return
    val profile = details.dmOtherMemberDetailsState
    PreferenceCategory(modifier = Modifier.tag(SpiralRoomDetailsTags.END)) {
        val block: @Composable () -> Unit = {
            when {
                end.block == EndRow.Shown && profile != null -> BlockUserSection(profile)
                end.block != EndRow.Hidden -> BlockUserPlaceholder()
                else -> Unit
            }
        }
        val report: @Composable (EndRow) -> Unit = { row ->
            if (row != EndRow.Hidden) {
                ListItem(
                    content = { Text(stringResource(CommonStrings.action_report_room)) },
                    leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.ChatProblem())),
                    style = ListItemStyle.Destructive,
                    enabled = row == EndRow.Shown,
                    onClick = onReportRoomClick,
                )
            }
        }
        val leave: @Composable (EndRow) -> Unit = { row ->
            if (row != EndRow.Hidden) {
                ListItem(
                    content = { Text(stringResource(CommonStrings.action_leave_room)) },
                    leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Leave())),
                    style = ListItemStyle.Destructive,
                    enabled = row == EndRow.Shown,
                    onClick = { details.eventSink(RoomDetailsEvent.LeaveRoom(needsConfirmation = true)) },
                )
            }
        }
        val blockWaiting: @Composable () -> Unit = { BlockUserPlaceholder() }
        val reportShown: @Composable () -> Unit = { report(end.report) }
        val reportWaiting: @Composable () -> Unit = { report(EndRow.Waiting) }
        val leaveShown: @Composable () -> Unit = { leave(end.leave) }
        val leaveWaiting: @Composable () -> Unit = { leave(EndRow.Waiting) }
        ReservedSlot(listOfNotNull(block, blockWaiting.takeIf { first.block == EndRow.Waiting }).toImmutableList())
        ReservedSlot(listOfNotNull(reportShown, reportWaiting.takeIf { first.report == EndRow.Waiting }).toImmutableList())
        ReservedSlot(listOfNotNull(leaveShown, leaveWaiting.takeIf { first.leave == EndRow.Waiting }).toImmutableList())
    }
    profile?.let { BlockUserDialogs(it) }
}
