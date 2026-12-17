/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.features.agents.impl.common.AgentStatusLine
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.common.PlaceholderBar
import io.element.android.features.agents.impl.common.PlaceholderCircle
import io.element.android.features.agents.impl.common.PlaceholderListRow
import io.element.android.features.agents.impl.common.agentToolsLine
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.agents.impl.common.silentPlaceholder
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.designsystem.atomic.atoms.CounterAtom
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** One agent (W5 § 4), laid out as Element's room details (AD32): the hero, then rows and sections. Edit is the pencil. */
@Composable
fun AgentDetailView(
    state: AgentDetailState,
    onOpen: (AgentPageTarget) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = "",
                navigationIcon = { BackButton(onClick = onBackClick) },
                actions = {
                    IconButton(
                        onClick = { onOpen(AgentPageTarget.Edit) },
                        enabled = state.hero != null,
                        modifier = Modifier.testTag(TestTags.spiralAgentEdit),
                    ) {
                        Icon(imageVector = CompoundIcons.Edit(), contentDescription = stringResource(SpiralStrings.screen_agents_action_edit))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        AddToChatDialogs(state = state.addToChat, onDismiss = { state.eventSink(AgentDetailEvent.ClearAddToChat) })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            AgentsSyncLine(line = state.line)
            Hero(hero = state.hero)
            HeroButtons(
                isEnabled = state.hero != null,
                isAdding = state.addToChat == AddToChatState.InProgress,
                isOpeningChat = state.isOpeningChat,
                onMessageClick = { state.eventSink(AgentDetailEvent.Message) },
                onAddToChatClick = { state.eventSink(AgentDetailEvent.AddToChat) },
            )
            if (state.isOwnerDmUnreachable) OwnerDmUnreachableBanner(name = state.hero?.name.orEmpty())
            state.verifications?.let { banner ->
                VerificationBannerRow(banner = banner, onClick = { onOpen(AgentPageTarget.Verification(banner.first)) })
            }
            NavigationRow(
                title = stringResource(SpiralStrings.action_agent_activity),
                icon = CompoundIcons.History(),
                onClick = { onOpen(AgentPageTarget.Activity(ActivityFilter.All)) },
            )
            NavigationRow(
                title = stringResource(SpiralStrings.action_agent_usage),
                icon = CompoundIcons.Chart(),
                onClick = { onOpen(AgentPageTarget.Usage) },
            )
            ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_detail_chats_section))
            AgentChats(
                chats = state.chats,
                emptyText = SpiralStrings.screen_agent_detail_no_rooms,
                onChatClick = { onOpen(AgentPageTarget.InRoom(it)) },
                onRetry = { state.eventSink(AgentDetailEvent.Retry) },
            )
            ListSectionHeader(title = stringResource(CommonStrings.common_settings))
            NavigationRow(
                title = stringResource(SpiralStrings.screen_agent_settings_people_title),
                icon = CompoundIcons.UserProfile(),
                onClick = { onOpen(AgentPageTarget.Settings(AgentSettingsSection.People)) },
            )
            NavigationRow(
                title = stringResource(SpiralStrings.screen_agent_edit_persona_section),
                icon = CompoundIcons.Reaction(),
                onClick = { onOpen(AgentPageTarget.Settings(AgentSettingsSection.Character)) },
            )
            if (state.showsCalls) {
                NavigationRow(
                    title = stringResource(SpiralStrings.screen_agent_settings_calls_title),
                    icon = CompoundIcons.VoiceCall(),
                    onClick = { onOpen(AgentPageTarget.Settings(AgentSettingsSection.Calls)) },
                )
            }
            ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_detail_control_section))
            ListItem(
                modifier = Modifier.testTag(TestTags.spiralAgentPause),
                supportingContent = { Text(stringResource(SpiralStrings.screen_agent_detail_pause_description)) },
                trailingContent = ListItemContent.Switch(checked = state.pause.isOn),
                enabled = state.pause.isEnabled,
                onClick = { state.eventSink(AgentDetailEvent.SetPaused(!state.pause.isOn)) },
            ) {
                Text(stringResource(SpiralStrings.screen_agent_detail_pause))
            }
            CountRow(
                title = stringResource(SpiralStrings.screen_agent_activity_filter_pending_consent),
                count = state.waiting,
                onClick = { onOpen(AgentPageTarget.Activity(ActivityFilter.PendingConsent)) },
            )
            CountRow(
                title = stringResource(SpiralStrings.screen_agent_detail_blocked),
                count = state.blocked,
                onClick = { onOpen(AgentPageTarget.Blocked) },
            )
        }
    }
}

/** Message first; side by side, stacked when the text is large. */
@Composable
private fun HeroButtons(
    isEnabled: Boolean,
    isAdding: Boolean,
    isOpeningChat: Boolean,
    onMessageClick: () -> Unit,
    onAddToChatClick: () -> Unit,
) {
    val message = @Composable { modifier: Modifier ->
        Button(
            text = stringResource(CommonStrings.action_message),
            onClick = onMessageClick,
            enabled = isEnabled,
            size = ButtonSize.Medium,
            // The chat is looked for, or the platform asked to give it back: a second tap is ignored meanwhile
            showProgress = isOpeningChat,
            modifier = modifier.testTag(TestTags.spiralAgentMessage),
        )
    }
    val addToChat = @Composable { modifier: Modifier ->
        OutlinedButton(
            text = stringResource(SpiralStrings.action_add_agent_to_chat),
            onClick = onAddToChatClick,
            enabled = isEnabled && !isAdding,
            size = ButtonSize.Medium,
            modifier = modifier.testTag(TestTags.spiralAgentAddToChat),
        )
    }
    val padding = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) {
        Column(modifier = padding.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            message(Modifier.fillMaxWidth())
            addToChat(Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier = padding.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            message(Modifier.weight(1f))
            addToChat(Modifier.weight(1f))
        }
    }
}

/** Where two buttons side by side no longer fit their words. */
private const val LARGE_FONT_SCALE = 1.5f

@Composable
private fun AddToChatDialogs(state: AddToChatState, onDismiss: () -> Unit) {
    when (state) {
        AddToChatState.Idle -> Unit
        AddToChatState.InProgress -> ProgressDialog()
        AddToChatState.NothingToPick -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_agent_detail_add_to_chat_empty_title),
            content = stringResource(SpiralStrings.screen_agent_detail_add_to_chat_empty_message),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = onDismiss,
        )
        AddToChatState.AlreadyInChat -> ErrorDialog(
            title = null,
            content = stringResource(SpiralStrings.screen_agent_detail_already_in_chat),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = onDismiss,
        )
        AddToChatState.Failed -> ErrorDialog(
            content = stringResource(SpiralStrings.screen_agent_detail_add_to_chat_failure),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = onDismiss,
        )
    }
}

@Composable
private fun Hero(hero: AgentHero?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (hero == null) {
            // The assistant's layout, until its card is known
            AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PlaceholderCircle(size = AvatarSize.RoomDetailsHeader.dp)
                    PlaceholderBar(style = ElementTheme.typography.fontHeadingMdBold, width = 180.dp)
                    PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 160.dp)
                    PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 200.dp)
                    PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 64.dp)
                }
            }
            return@Column
        }
        Avatar(
            avatarData = AvatarData(id = hero.userId.value, name = hero.name, url = hero.avatarUrl, size = AvatarSize.RoomDetailsHeader),
            avatarType = AvatarType.User,
        )
        Text(
            text = hero.name,
            style = ElementTheme.typography.fontHeadingMdBold,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (hero.isPersonalAssistant) {
            Text(
                text = stringResource(SpiralStrings.screen_agent_detail_kind_personal_assistant),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            // Left to right in any language, and read as it is written
            text = hero.userId.value,
            style = ElementTheme.typography.fontBodySmRegular.forMatrixId(),
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        hero.status?.let { AgentStatusLine(status = it) }
    }
}

/**
 * As iOS 1.0.4 draws it: a glyph and the words, which point at the hero's Message; that one invites the person back (operator,
 * 2026-11-29: «Без другої кнопки»).
 */
@Composable
private fun OwnerDmUnreachableBanner(name: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(imageVector = CompoundIcons.ChatProblem(), contentDescription = null, tint = ElementTheme.colors.iconCriticalPrimary)
        Text(
            modifier = Modifier.weight(1f),
            text = stringResource(SpiralStrings.screen_agent_detail_owner_dm_unreachable, name),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textPrimary,
        )
    }
}

@Composable
private fun VerificationBannerRow(banner: VerificationBanner, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(imageVector = CompoundIcons.Shield(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
        Text(
            text = pluralStringResource(SpiralPlurals.screen_agent_detail_verification_banner, banner.count, banner.count),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        // The text says the number already: a screen reader reads it once
        Box(modifier = Modifier.clearAndSetSemantics {}) {
            CounterAtom(count = banner.count, isCritical = true)
        }
    }
}

@Composable
private fun NavigationRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    ListItem(
        leadingContent = ListItemContent.Icon(IconSource.Vector(icon)),
        onClick = onClick,
    ) {
        Text(title)
    }
}

/** An agent's chats, on its page and on their own screen; [emptyText] says there are none. */
@Composable
internal fun AgentChats(
    chats: AgentChatsState,
    @StringRes emptyText: Int,
    onChatClick: (RoomId) -> Unit,
    onRetry: () -> Unit,
) {
    when (chats) {
        is AgentChatsState.Loading -> AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
            Column {
                repeat(chats.count) { PlaceholderListRow() }
            }
        }
        AgentChatsState.Failed -> ListItem(
            supportingContent = { Text(stringResource(SpiralStrings.screen_agent_detail_error_title)) },
            trailingContent = ListItemContent.Custom {
                TextButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
            },
        ) {}
        AgentChatsState.Empty -> ListItem(
            supportingContent = null,
        ) {
            Text(
                text = stringResource(emptyText),
                color = ElementTheme.colors.textSecondary,
            )
        }
        is AgentChatsState.Rows -> chats.rows.forEach { row ->
            ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(if (row.isDm) CompoundIcons.User() else CompoundIcons.Chat())),
                supportingContent = { Text(agentToolsLine(row.tools)) },
                onClick = { onChatClick(row.roomId) },
            ) {
                Text(roomTitle(row.title))
            }
        }
    }
}

@Composable
internal fun roomTitle(title: AgentRoomTitle): String = when (title) {
    AgentRoomTitle.OwnerDm -> stringResource(SpiralStrings.screen_agent_room_owner_dm)
    is AgentRoomTitle.Name -> title.name
    AgentRoomTitle.NoName -> stringResource(CommonStrings.common_no_room_name)
}

@Composable
private fun CountRow(
    title: String,
    count: CountSlot,
    onClick: () -> Unit,
) {
    ListItem(
        trailingContent = ListItemContent.Custom {
            when (count) {
                CountSlot.Loading -> PlaceholderBar(
                    style = ElementTheme.typography.fontBodyMdRegular,
                    width = 24.dp,
                    modifier = Modifier.silentPlaceholder(),
                )
                CountSlot.Unknown -> Unit
                is CountSlot.Count -> Text(
                    text = if (count.isMore) "${count.value}+" else count.value.toString(),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        },
        onClick = onClick,
    ) {
        Text(title)
    }
}

@PreviewsDayNight
@Composable
internal fun AgentDetailViewPreview(@PreviewParameter(AgentDetailStatePreviewParam::class) state: AgentDetailState) = ElementPreview {
    AgentDetailView(state = state, onOpen = {}, onBackClick = {})
}
