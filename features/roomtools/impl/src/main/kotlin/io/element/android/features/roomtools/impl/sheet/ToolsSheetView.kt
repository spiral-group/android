/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roomtools.api.words.RoomToolRow
import io.element.android.features.roomtools.api.words.kindIcon
import io.element.android.features.roomtools.api.words.kindTitle
import io.element.android.features.roomtools.api.words.writeErrorText
import io.element.android.features.roomtools.impl.common.AfterPlaceholderDelay
import io.element.android.features.roomtools.impl.common.AgentJoiningLine
import io.element.android.features.roomtools.impl.common.PlaceholderBar
import io.element.android.features.roomtools.impl.common.PlaceholderCircle
import io.element.android.features.roomtools.impl.common.PlaceholderListRow
import io.element.android.features.roomtools.impl.common.loadingSemantics
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** The chat's tools (W6 § 4.1): a screen over the room, as Element has no sheet with its own stack. Back is Done. */
@Composable
fun ToolsSheetView(
    state: ToolsSheetState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(SpiralStrings.screen_chat_tools_title),
                            style = ElementTheme.typography.fontBodyLgMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        state.roomName?.let {
                            Text(text = it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary, maxLines = 1)
                        }
                    }
                },
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag(TestTags.spiralRoomToolsSheet),
        ) {
            when (val content = state.content) {
                SheetContent.Loading -> item(key = "loading") { LoadingGroup() }
                SheetContent.Failed -> item(key = "failed") {
                    RetryRow(text = stringResource(SpiralStrings.screen_agent_sheet_load_failed), onRetry = { state.eventSink(ToolsSheetEvent.Retry) })
                }
                is SheetContent.Loaded -> loaded(state, content)
            }
            // Nothing to show and nothing to do: say who can add an agent, as iOS (staging day 2026-12-10)
            if (!state.canAddAgent && state.content.hasNoAgents()) {
                item(key = "only-admins") {
                    ListItem(supportingContent = { Text(stringResource(SpiralStrings.screen_native_call_assistants_reason_ask_to_join_detail)) }) {
                        Text(stringResource(SpiralStrings.screen_native_call_assistants_reason_ask_to_join))
                    }
                }
            }
            if (state.canAddAgent) {
                item(key = "add-agent") {
                    ListItem(
                        modifier = Modifier.testTag(TestTags.spiralRoomToolsAddAgent),
                        style = ListItemStyle.Primary,
                        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Plus())),
                        onClick = { state.eventSink(ToolsSheetEvent.AddAgent) },
                    ) {
                        Text(stringResource(SpiralStrings.screen_agent_sheet_add_agent))
                    }
                }
            }
        }
    }
    state.dialog?.let { SheetDialogView(it, state.eventSink) }
}

private fun SheetContent.hasNoAgents() =
    this is SheetContent.Loaded && yours.isEmpty() && others.isEmpty() && yoursPending.isEmpty() && othersPending.isEmpty()

private fun LazyListScope.loaded(state: ToolsSheetState, content: SheetContent.Loaded) {
    val isRemoving = state.removingAgentId != null || state.removingUserId != null
    if (content.yours.isNotEmpty() || content.yoursPending.isNotEmpty()) {
        item(key = "yours-header") { ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_sheet_yours_header), hasDivider = false) }
    }
    content.yours.forEach { group ->
        item(key = "agent-${group.agent.agentId}") {
            AgentRow(
                avatarId = group.agent.matrixUserId,
                name = group.agent.name,
                avatarUrl = group.agent.avatarUrl,
                subtitle = null,
                isRemoving = state.removingAgentId == group.agent.agentId,
                removeLabel = stringResource(SpiralStrings.screen_agent_in_room_remove),
                // An agent whose id isn't a Matrix id has no profile, and no «Remove from room» (its chat with the owner can't be looked up)
                onProfile = group.agent.userId?.let { userId -> { state.eventSink(ToolsSheetEvent.OpenProfile(userId)) } },
                onRemove = if (group.canRemove && !isRemoving) {
                    { state.eventSink(ToolsSheetEvent.AskRemove(group.agent.agentId)) }
                } else {
                    null
                },
            )
        }
        items(group.tools, key = { "tool-${group.agent.agentId}-${it.key}" }) { tool ->
            ToolRowView(tool = tool, onClick = { state.eventSink(ToolsSheetEvent.OpenTool(group.agent.agentId, tool.key)) })
        }
        addRows(group, state.eventSink)
    }
    pendingRows(content.yoursPending, state, isRemoving)
    if (content.others.isNotEmpty() || content.othersPending.isNotEmpty()) {
        item(key = "others-header") {
            ListSectionHeader(
                title = stringResource(SpiralStrings.screen_agent_sheet_others_header),
                hasDivider = content.yours.isNotEmpty() || content.yoursPending.isNotEmpty(),
            )
        }
    }
    content.others.forEach { group ->
        item(key = "agent-${group.agent.agentId}") {
            AgentRow(
                avatarId = group.agent.matrixUserId,
                name = group.agent.name,
                avatarUrl = group.agent.avatarUrl,
                subtitle = group.ownerName?.let { stringResource(SpiralStrings.screen_chat_tools_other_agent_owner, it) },
                isRemoving = state.removingUserId != null && state.removingUserId == group.agent.userId,
                removeLabel = stringResource(SpiralStrings.screen_native_call_assistants_remove_from_chat),
                onProfile = null,
                onRemove = group.agent.userId?.takeIf { group.canRemove && !isRemoving }?.let { userId ->
                    { state.eventSink(ToolsSheetEvent.AskRemoveFromChat(userId)) }
                },
            )
        }
        items(group.tools, key = { "tool-${group.agent.agentId}-${it.key}" }) { tool ->
            ToolRowView(tool = tool, onClick = { state.eventSink(ToolsSheetEvent.OpenTool(group.agent.agentId, tool.key)) })
        }
    }
    pendingRows(content.othersPending, state, isRemoving)
    if (content.others.isNotEmpty() || content.othersPending.isNotEmpty()) {
        item(key = "others-footer") { ListSupportingText(text = stringResource(SpiralStrings.screen_agent_sheet_others_footer)) }
    }
}

/** Invited agents, «Pending»; «Remove from chat» revokes the invite. */
private fun LazyListScope.pendingRows(rows: List<PendingAgent>, state: ToolsSheetState, isRemoving: Boolean) {
    items(rows, key = { "pending-${it.userId.value}" }) { pending ->
        AgentRow(
            avatarId = pending.userId.value,
            name = pending.name,
            avatarUrl = pending.avatarUrl,
            subtitle = stringResource(SpiralStrings.spiral_screen_room_member_list_pending_status),
            isRemoving = state.removingUserId == pending.userId,
            removeLabel = stringResource(SpiralStrings.screen_native_call_assistants_remove_from_chat),
            onProfile = null,
            onRemove = if (pending.canRemove && !isRemoving) {
                { state.eventSink(ToolsSheetEvent.AskRemoveFromChat(pending.userId)) }
            } else {
                null
            },
        )
    }
}

private fun LazyListScope.addRows(group: OwnAgentGroup, eventSink: (ToolsSheetEvent) -> Unit) {
    val agentId = group.agent.agentId
    when (val add = group.add) {
        AddRows.AddTool -> item(key = "add-tool-$agentId") {
            ActionRow(text = stringResource(SpiralStrings.screen_agent_in_room_add_tool), onClick = { eventSink(ToolsSheetEvent.OpenKinds(agentId)) })
        }
        AddRows.CatalogLoading -> item(key = "add-loading-$agentId") {
            AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) { QuickAddPlaceholders() }
        }
        AddRows.CatalogJoining -> item(key = "add-joining-$agentId") {
            AgentJoiningLine { QuickAddPlaceholders() }
        }
        AddRows.CatalogFailed -> item(key = "add-failed-$agentId") {
            RetryRow(text = stringResource(SpiralStrings.screen_add_tool_load_failed), onRetry = { eventSink(ToolsSheetEvent.RetryCatalog(agentId)) })
        }
        is AddRows.Quick -> {
            items(add.kinds, key = { "quick-$agentId-${it.name}" }) { kind ->
                ListItem(
                    leadingContent = ListItemContent.Icon(IconSource.Vector(kindIcon(kind))),
                    onClick = { eventSink(ToolsSheetEvent.OpenKind(agentId, kind)) },
                ) {
                    Text(kindTitle(kind))
                }
            }
            if (add.hasMore) {
                item(key = "all-tools-$agentId") {
                    ActionRow(text = stringResource(SpiralStrings.screen_chat_tools_all_tools), onClick = { eventSink(ToolsSheetEvent.OpenKinds(agentId)) })
                }
            }
        }
    }
}

/** The quick kinds' places while they load: the same height whether the agent is joining or not, so the sheet doesn't grow and shrink. */
@Composable
private fun QuickAddPlaceholders() {
    Column {
        PlaceholderListRow(hasSupportingLine = false)
        PlaceholderListRow(hasSupportingLine = false)
    }
}

/** An agent's row; its ⋯ holds the profile and removal, whichever it is given, and none without either. */
@Composable
private fun AgentRow(
    avatarId: String,
    name: String,
    avatarUrl: String?,
    subtitle: String?,
    isRemoving: Boolean,
    removeLabel: String,
    onProfile: (() -> Unit)?,
    onRemove: (() -> Unit)?,
) {
    ListItem(
        leadingContent = ListItemContent.Custom {
            Avatar(
                avatarData = AvatarData(avatarId, name, avatarUrl, AvatarSize.UserListItem),
                avatarType = AvatarType.User,
            )
        },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = when {
            isRemoving -> ListItemContent.Custom { CircularProgressIndicator(modifier = Modifier.size(24.dp)) }
            onProfile != null || onRemove != null -> ListItemContent.Custom {
                AgentMenu(onProfile = onProfile, removeLabel = removeLabel, onRemove = onRemove)
            }
            else -> null
        },
    ) {
        Text(text = name, style = ElementTheme.typography.fontBodyLgMedium)
    }
}

@Composable
private fun AgentMenu(onProfile: (() -> Unit)?, removeLabel: String, onRemove: (() -> Unit)?) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isExpanded = true }) {
            Icon(imageVector = CompoundIcons.OverflowVertical(), contentDescription = stringResource(SpiralStrings.screen_profile_action_more))
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            if (onProfile != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(SpiralStrings.spiral_screen_bottom_sheet_manage_room_member_member_user_info)) },
                    leadingIcon = { Icon(imageVector = CompoundIcons.UserProfile(), contentDescription = null) },
                    onClick = {
                        isExpanded = false
                        onProfile()
                    },
                )
            }
            if (onRemove != null) {
                DropdownMenuItem(
                    text = { Text(removeLabel, color = ElementTheme.colors.textCriticalPrimary) },
                    leadingIcon = { Icon(imageVector = CompoundIcons.Delete(), contentDescription = null, tint = ElementTheme.colors.iconCriticalPrimary) },
                    onClick = {
                        isExpanded = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun ToolRowView(tool: ToolRowItem, onClick: () -> Unit) {
    RoomToolRow(row = tool.row, kind = tool.kind, onClick = onClick, modifier = Modifier.testTag(TestTags.spiralRoomToolsRow))
}

@Composable
private fun ActionRow(text: String, onClick: () -> Unit) {
    ListItem(
        style = ListItemStyle.Primary,
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Plus())),
        onClick = onClick,
    ) {
        Text(text)
    }
}

@Composable
internal fun RetryRow(text: String, onRetry: () -> Unit) {
    ListItem(
        trailingContent = ListItemContent.Custom { TextButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry) },
    ) {
        Text(text = text, color = ElementTheme.colors.textSecondary)
    }
}

/** One agent and two rows under "Your agents", at their final height. */
@Composable
private fun LoadingGroup() {
    AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
        Column {
            ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_sheet_yours_header), hasDivider = false)
            ListItem(leadingContent = ListItemContent.Custom { PlaceholderCircle(size = AvatarSize.UserListItem.dp) }) {
                PlaceholderBar(style = ElementTheme.typography.fontBodyLgMedium, width = 120.dp)
            }
            PlaceholderListRow()
            PlaceholderListRow()
        }
    }
}

@Composable
private fun SheetDialogView(dialog: SheetDialog, eventSink: (ToolsSheetEvent) -> Unit) {
    val dismiss = { eventSink(ToolsSheetEvent.DismissDialog) }
    when (dialog) {
        is SheetDialog.Unavailable -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_agent_capabilities_unavailable),
            content = stringResource(SpiralStrings.screen_agent_tools_list_unavailable_message),
            eventSink = eventSink,
        )
        is SheetDialog.NeedsUpdate -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_agent_tools_list_needs_update_title),
            content = stringResource(SpiralStrings.screen_agent_tools_list_needs_update_message),
            eventSink = eventSink,
        )
        is SheetDialog.NotEditableHere -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_agent_tools_list_not_editable_title),
            content = stringResource(SpiralStrings.screen_agent_tools_list_not_editable_message),
            eventSink = eventSink,
        )
        is SheetDialog.CallTranslationLater -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_arm_tool_live_call_title),
            content = stringResource(SpiralStrings.screen_agent_tools_list_live_translate_later),
            eventSink = eventSink,
        )
        is SheetDialog.ConfirmRemove -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_agent_in_room_remove_alert_title),
            content = stringResource(SpiralStrings.screen_agent_in_room_remove_alert_message),
            submitText = stringResource(CommonStrings.action_remove),
            destructiveSubmit = true,
            onSubmitClick = { eventSink(ToolsSheetEvent.ConfirmRemove) },
            onDismiss = dismiss,
        )
        is SheetDialog.ConfirmRemoveFromChat -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_native_call_assistants_remove_from_chat_title, dialog.name),
            // An agent that never joined ran nothing here: its invite is cancelled
            content = if (dialog.isPending) {
                stringResource(SpiralStrings.screen_room_agents_cancel_invite_message, dialog.name)
            } else {
                stringResource(SpiralStrings.screen_room_agents_remove_from_chat_message, dialog.name)
            },
            submitText = stringResource(SpiralStrings.screen_native_call_assistants_remove),
            destructiveSubmit = true,
            onSubmitClick = { eventSink(ToolsSheetEvent.ConfirmRemoveFromChat) },
            onDismiss = dismiss,
        )
        is SheetDialog.RemoveFromChatFailed -> ErrorDialog(content = stringResource(SpiralStrings.screen_agent_in_room_remove_failure), onSubmit = dismiss)
        is SheetDialog.RemoveFailed -> ErrorDialog(content = stringResource(SpiralStrings.screen_agent_in_room_remove_failure), onSubmit = dismiss)
        is SheetDialog.TurnOffFailed -> ErrorDialog(content = writeErrorText(dialog.error), onSubmit = dismiss)
    }
}

@Composable
private fun TurnOffDialog(title: String, content: String, eventSink: (ToolsSheetEvent) -> Unit) {
    ConfirmationDialog(
        title = title,
        content = content,
        submitText = stringResource(SpiralStrings.screen_arm_tool_turn_off),
        destructiveSubmit = true,
        onSubmitClick = { eventSink(ToolsSheetEvent.TurnOff) },
        onDismiss = { eventSink(ToolsSheetEvent.DismissDialog) },
    )
}

@PreviewsDayNight
@Composable
internal fun ToolsSheetViewPreview(@PreviewParameter(ToolsSheetStatePreviewParam::class) state: ToolsSheetState) = ElementPreview {
    ToolsSheetView(state = state, onBackClick = {})
}

@PreviewsDayNight
@Composable
internal fun NotEditableToolRowPreview(@PreviewParameter(NotEditableToolsSheetStatePreviewParam::class) state: ToolsSheetState) = ElementPreview {
    ToolsSheetView(state = state, onBackClick = {})
}
