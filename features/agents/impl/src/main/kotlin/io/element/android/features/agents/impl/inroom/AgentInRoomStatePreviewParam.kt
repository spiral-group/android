/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolWriteError
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * iOS's two (no tools; the owner's own chat), tools in the room's words, loading, failed, removing, the confirmation and its failure;
 * then one in the agent's read model's words, the tools loading, a tap being answered and the tools' dialogs.
 */
internal class AgentInRoomStatePreviewParam : PreviewParameterProvider<AgentInRoomState> {
    private val translate = AgentRoomTool("t1", RoomToolKind.Translate, ToolMoment.Messages, AudienceScope.Anyone, persistentListOf("uk"))
    private val simplify = AgentRoomTool(
        "t2",
        RoomToolKind.Simplify,
        ToolMoment.Messages,
        AudienceScope.SpecificSenders(listOf("@olia:spiral.md")),
        persistentListOf(),
    )
    private val summary = AgentRoomTool("t3", RoomToolKind.CallSummary, ToolMoment.Calls, AudienceScope.Anyone, persistentListOf())
    private val everyMessage = ToolRowSubtitle.Runs(ToolMoment.Messages, AudienceScope.Anyone)
    private val notEditable = ToolRowSubtitle.RunsNotEditable(ToolMoment.Messages, AudienceScope.SpecificSenders(listOf("@olia:spiral.md")))
    private val tools = listOf(
        AgentInRoomTool(translate, ToolRow(ToolLabel(RoomToolKind.Translate, language = "uk"), everyMessage)),
        AgentInRoomTool(simplify, ToolRow(ToolLabel(RoomToolKind.Simplify), notEditable)),
        AgentInRoomTool(summary, ToolRow(ToolLabel(RoomToolKind.CallSummary), ToolRowSubtitle.Unavailable)),
    )

    override val values = sequenceOf(
        anAgentInRoomState(loaded()),
        anAgentInRoomState(loaded(title = AgentRoomTitle.OwnerDm, canRemove = false)),
        anAgentInRoomState(loaded(tools = tools)),
        anAgentInRoomState(AgentInRoomContent.Loading),
        anAgentInRoomState(AgentInRoomContent.Failed),
        anAgentInRoomState(loaded(tools = tools), AgentInRoomRemove.Removing),
        anAgentInRoomState(loaded(), AgentInRoomRemove.Confirming),
        anAgentInRoomState(loaded(), AgentInRoomRemove.Failed),
        // G3's, after the ones recorded before it
        anAgentInRoomState(loaded(tools = listOf(tools[0], AgentInRoomTool(simplify, row = null)))),
        anAgentInRoomState(loaded(tools = tools, isLoadingTools = true)),
        // The room's read writes the id as the server did; the agent's rows have it in lower case: the spinner is on the row all the same
        anAgentInRoomState(loaded(tools = tools), openingToolId = "T2"),
        anAgentInRoomState(loaded(tools = tools), dialog = AgentToolDialog.ToolUnavailable),
        anAgentInRoomState(loaded(tools = tools), dialog = AgentToolDialog.NotEditableHere("t2")),
        anAgentInRoomState(loaded(tools = tools), dialog = AgentToolDialog.TurnOffFailed(ToolWriteError.Server)),
        // Read again after a tool's change: each placeholder as high as the row above it (hardening 11)
        anAgentInRoomState(loaded(tools = tools, isRereadingTools = true), openingToolId = "t1"),
    )

    private fun loaded(
        title: AgentRoomTitle = AgentRoomTitle.Name("Team chat"),
        tools: List<AgentInRoomTool> = emptyList(),
        isLoadingTools: Boolean = false,
        isRereadingTools: Boolean = false,
        canRemove: Boolean = true,
    ) = AgentInRoomContent.Loaded(
        title = title,
        agentName = "Personal Assistant",
        tools = tools.toImmutableList(),
        isLoadingTools = isLoadingTools,
        isRereadingTools = isRereadingTools,
        canRemove = canRemove,
    )
}

internal fun anAgentInRoomState(
    content: AgentInRoomContent,
    remove: AgentInRoomRemove = AgentInRoomRemove.Idle,
    openingToolId: String? = null,
    dialog: AgentToolDialog? = null,
) = AgentInRoomState(content = content, remove = remove, openingToolId = openingToolId, dialog = dialog, eventSink = {})
