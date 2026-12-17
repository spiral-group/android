/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.PlaceholderCircle
import io.element.android.features.agents.impl.common.PlaceholderListRow
import io.element.android.features.agents.impl.common.PlaceholderText
import io.element.android.features.agents.impl.common.agentToolLine
import io.element.android.features.agents.impl.common.agentToolName
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.agents.impl.common.silentPlaceholder
import io.element.android.features.agents.impl.detail.roomTitle
import io.element.android.features.roomtools.api.words.RoomToolRow
import io.element.android.features.roomtools.api.words.kindIcon
import io.element.android.features.roomtools.api.words.toolLabelText
import io.element.android.features.roomtools.api.words.toolSubtitleText
import io.element.android.features.roomtools.api.words.writeErrorText
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/** An agent in one chat (W5 § 4.5): open the chat, its tools there, take it out of the chat. */
@Composable
fun AgentInRoomView(
    state: AgentInRoomState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val loaded = state.content as? AgentInRoomContent.Loaded
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    if (loaded != null) {
                        Column {
                            Text(
                                text = roomTitle(loaded.title),
                                modifier = Modifier.semantics { heading() },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = loaded.agentName,
                                style = ElementTheme.typography.fontBodySmRegular,
                                color = ElementTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            when (val content = state.content) {
                AgentInRoomContent.Loading,
                AgentInRoomContent.Gone -> AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
                    Column {
                        repeat(PLACEHOLDER_ROWS) { PlaceholderListRow(modifier = Modifier.silentPlaceholder(), hasSupportingLine = false) }
                    }
                }
                AgentInRoomContent.Failed -> Failure(onRetry = { state.eventSink(AgentInRoomEvent.Retry) })
                is AgentInRoomContent.Loaded -> Loaded(content, state)
            }
        }
    }
    when (state.remove) {
        AgentInRoomRemove.Confirming -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_agent_in_room_remove_alert_title),
            content = stringResource(SpiralStrings.screen_agent_in_room_remove_alert_message),
            submitText = stringResource(CommonStrings.action_remove),
            destructiveSubmit = true,
            onSubmitClick = { state.eventSink(AgentInRoomEvent.ConfirmRemove) },
            onDismiss = { state.eventSink(AgentInRoomEvent.CancelRemove) },
        )
        AgentInRoomRemove.Failed -> ErrorDialog(
            content = stringResource(SpiralStrings.screen_agent_in_room_remove_failure),
            onSubmit = { state.eventSink(AgentInRoomEvent.CancelRemove) },
        )
        AgentInRoomRemove.Idle,
        AgentInRoomRemove.Removing -> Unit
    }
    state.dialog?.let { ToolDialog(it, state.eventSink) }
}

@Composable
private fun Loaded(content: AgentInRoomContent.Loaded, state: AgentInRoomState) {
    val isRemoving = state.remove == AgentInRoomRemove.Removing
    Column {
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Chat())),
            enabled = !isRemoving,
            onClick = { state.eventSink(AgentInRoomEvent.OpenChat) },
        ) {
            Text(stringResource(SpiralStrings.screen_agent_in_room_open_chat))
        }
        ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_in_room_section_title), hasDivider = false)
        if (content.tools.isEmpty()) {
            ListItem { Text(stringResource(SpiralStrings.screen_agent_in_room_no_tools)) }
        } else if (content.isLoadingTools) {
            // Until the room's read gives the rows their words, they are the rows with the agent's rooms' words, redacted (iOS,
            // decision 330), so the list keeps its size. A «· Can't be changed here» that the read adds may still wrap a line, as on iOS.
            AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
                Column {
                    content.tools.forEach { item -> LoadingToolRow(item.tool) }
                }
            }
        } else if (content.isRereadingTools) {
            // The presenter waited its moment already: the placeholders show at once, each as high as the row it stands for
            Column(modifier = Modifier.loadingSemantics()) {
                content.tools.forEach { item -> RereadingToolRow(item) }
            }
        } else {
            content.tools.forEach { item ->
                ToolRow(item = item, state = state, isEnabled = !isRemoving && state.openingToolId == null)
            }
        }
        // Always offered, with no tools too (iOS the same)
        ListItem(
            style = ListItemStyle.Primary,
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Plus())),
            enabled = !isRemoving && state.openingToolId == null,
            onClick = { state.eventSink(AgentInRoomEvent.AddTool) },
        ) {
            Text(stringResource(SpiralStrings.screen_agent_in_room_add_tool))
        }
        if (content.canRemove) {
            ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Leave())),
                style = ListItemStyle.Destructive,
                enabled = !isRemoving && state.openingToolId == null,
                onClick = { state.eventSink(AgentInRoomEvent.Remove) },
                trailingContent = if (isRemoving) ListItemContent.Custom { CircularProgressIndicator() } else null,
            ) {
                Text(stringResource(SpiralStrings.screen_agent_in_room_remove))
            }
        }
    }
}

@Composable
private fun ToolRow(item: AgentInRoomTool, state: AgentInRoomState, isEnabled: Boolean) {
    val tool = item.tool
    // The room's read writes an id as the server did, the agent's read model in lower case: the same tool
    val isOpening = state.openingToolId.equals(tool.id, ignoreCase = true)
    val onClick = { state.eventSink(AgentInRoomEvent.SelectTool(tool.id)) }
    if (item.row != null) {
        RoomToolRow(row = item.row, kind = tool.kind, onClick = onClick, enabled = isEnabled, isOpening = isOpening)
    } else {
        // The room's read failed or doesn't list it: the agent's read model's words
        val line = agentToolLine(tool)
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(kindIcon(tool.kind))),
            supportingContent = line?.let { { Text(it) } },
            trailingContent = if (isOpening) ListItemContent.Custom { CircularProgressIndicator() } else null,
            enabled = isEnabled,
            onClick = onClick,
        ) {
            Text(agentToolName(tool))
        }
    }
}

/** A tool's row with the agent's rooms' words, redacted: as high as the row it stands for. */
@Composable
private fun LoadingToolRow(tool: AgentRoomTool) {
    val line = agentToolLine(tool)
    ListItem(
        modifier = Modifier.silentPlaceholder(),
        leadingContent = ListItemContent.Custom { PlaceholderCircle(size = 24.dp) },
        supportingContent = line?.let { { PlaceholderText(it) } },
    ) {
        PlaceholderText(agentToolName(tool))
    }
}

/** A row drawn with the room's words while the agent's chats are read again, redacted: as high as the row it was. */
@Composable
private fun RereadingToolRow(item: AgentInRoomTool) {
    val row = item.row ?: return LoadingToolRow(item.tool)
    val subtitle = toolSubtitleText(row.subtitle)
    ListItem(
        modifier = Modifier.silentPlaceholder(),
        leadingContent = ListItemContent.Custom { PlaceholderCircle(size = 24.dp) },
        supportingContent = subtitle?.let { { PlaceholderText(it) } },
        trailingContent = if (row.subtitle == ToolRowSubtitle.Unavailable) {
            ListItemContent.Custom {
                PlaceholderText(stringResource(SpiralStrings.screen_agent_capabilities_unavailable), modifier = Modifier.widthIn(max = 128.dp))
            }
        } else {
            null
        },
    ) {
        PlaceholderText(toolLabelText(row.title))
    }
}

/** The room's own tools list's dialogs (ToolsSheetView), and «Couldn't open this tool». */
@Composable
private fun ToolDialog(dialog: AgentToolDialog, eventSink: (AgentInRoomEvent) -> Unit) {
    val dismiss = { eventSink(AgentInRoomEvent.DismissDialog) }
    when (dialog) {
        AgentToolDialog.ToolUnavailable -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_agent_in_room_tool_unavailable),
            content = stringResource(SpiralStrings.screen_agent_in_room_tool_unavailable_message),
            onSubmit = dismiss,
        )
        is AgentToolDialog.Unavailable -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_agent_capabilities_unavailable),
            content = stringResource(SpiralStrings.screen_agent_tools_list_unavailable_message),
            eventSink = eventSink,
        )
        is AgentToolDialog.NeedsUpdate -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_agent_tools_list_needs_update_title),
            content = stringResource(SpiralStrings.screen_agent_tools_list_needs_update_message),
            eventSink = eventSink,
        )
        is AgentToolDialog.NotEditableHere -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_agent_tools_list_not_editable_title),
            content = stringResource(SpiralStrings.screen_agent_tools_list_not_editable_message),
            eventSink = eventSink,
        )
        is AgentToolDialog.CallTranslationLater -> TurnOffDialog(
            title = stringResource(SpiralStrings.screen_arm_tool_live_call_title),
            content = stringResource(SpiralStrings.screen_agent_tools_list_live_translate_later),
            eventSink = eventSink,
        )
        is AgentToolDialog.TurnOffFailed -> ErrorDialog(content = writeErrorText(dialog.error), onSubmit = dismiss)
    }
}

@Composable
private fun TurnOffDialog(title: String, content: String, eventSink: (AgentInRoomEvent) -> Unit) {
    ConfirmationDialog(
        title = title,
        content = content,
        submitText = stringResource(SpiralStrings.screen_arm_tool_turn_off),
        destructiveSubmit = true,
        onSubmitClick = { eventSink(AgentInRoomEvent.TurnOff) },
        onDismiss = { eventSink(AgentInRoomEvent.DismissDialog) },
    )
}

@Composable
private fun Failure(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_agent_detail_error_title),
            modifier = Modifier.semantics { heading() },
            style = ElementTheme.typography.fontHeadingSmMedium,
            textAlign = TextAlign.Center,
        )
        TextButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
    }
}

/** Open chat, a tool and Remove. */
private const val PLACEHOLDER_ROWS = 3

@PreviewsDayNight
@Composable
internal fun AgentInRoomViewPreview(@PreviewParameter(AgentInRoomStatePreviewParam::class) state: AgentInRoomState) = ElementPreview {
    AgentInRoomView(state = state, onBackClick = {})
}
