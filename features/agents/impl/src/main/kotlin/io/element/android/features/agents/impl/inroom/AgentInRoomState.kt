/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolWriteError
import kotlinx.collections.immutable.ImmutableList

/**
 * One of an agent's chats from the agent's side (W5 § 4.5, G3): the chat, the agent's tools in it, which open as the chat's own tools list
 * opens them, «Add a tool», and taking the agent out of it.
 */
@Immutable
data class AgentInRoomState(
    val content: AgentInRoomContent,
    val remove: AgentInRoomRemove,
    /** The tool whose tap is being answered; every other tool waits. */
    val openingToolId: String?,
    val dialog: AgentToolDialog?,
    val eventSink: (AgentInRoomEvent) -> Unit,
)

@Immutable
sealed interface AgentInRoomContent {
    /** The agent, the device's room list or whether this is the owner's own chat with it is unread: nothing that could change shows. */
    data object Loading : AgentInRoomContent

    /** Nothing held and the read failed. */
    data object Failed : AgentInRoomContent

    /** The agent isn't in this chat any more: the page goes. */
    data object Gone : AgentInRoomContent

    data class Loaded(
        val title: AgentRoomTitle,
        val agentName: String,
        /** As the agent's read model has them, in its order. */
        val tools: ImmutableList<AgentInRoomTool>,
        /** Until the room's own read and its catalog answered once: the rows are placeholders of their final size. */
        val isLoadingTools: Boolean,
        /** Read again after a tool changed, and still not answered past a moment: the rows are placeholders now, without a delay of their own. */
        val isRereadingTools: Boolean = false,
        /** Not in the owner's own chat with the agent: the agent stays there. */
        val canRemove: Boolean,
    ) : AgentInRoomContent
}

/**
 * One tool's row: the words of the room's own tools list ([row], the SDK's `ownToolRow` from the room's read and its catalog), else, when
 * that read failed or doesn't list it, the agent's read model's ([tool]).
 */
@Immutable
data class AgentInRoomTool(val tool: AgentRoomTool, val row: ToolRow?)

/** What a tap on a tool, or its turn off, says (iOS `AgentInRoomScreenAlertType`). */
@Immutable
sealed interface AgentToolDialog {
    /** The room's read has no such tool of the person's: in a chat they aren't in, it can't be read at all. */
    data object ToolUnavailable : AgentToolDialog

    /** On, but it can't fire here: Cancel or Turn off. */
    data class Unavailable(val toolId: String) : AgentToolDialog

    /** Newer than this build: Cancel or Turn off. */
    data class NeedsUpdate(val toolId: String) : AgentToolDialog

    /** The form can't say it: Cancel or Turn off. */
    data class NotEditableHere(val toolId: String) : AgentToolDialog

    /** Call translation has no form in this version (AD38): Cancel or Turn off. */
    data class CallTranslationLater(val toolId: String) : AgentToolDialog

    data class TurnOffFailed(val error: ToolWriteError) : AgentToolDialog
}

@Immutable
sealed interface AgentInRoomRemove {
    data object Idle : AgentInRoomRemove

    data object Confirming : AgentInRoomRemove

    /** Sent once; nothing else can be tapped. */
    data object Removing : AgentInRoomRemove

    data object Failed : AgentInRoomRemove
}

sealed interface AgentInRoomEvent {
    data object OpenChat : AgentInRoomEvent

    data object Remove : AgentInRoomEvent

    data object ConfirmRemove : AgentInRoomEvent

    data object CancelRemove : AgentInRoomEvent

    data object Retry : AgentInRoomEvent

    /** «Add a tool»: the agent's kinds here. */
    data object AddTool : AgentInRoomEvent

    /** A tool's row, by its id. */
    data class SelectTool(val toolId: String) : AgentInRoomEvent

    /** Turn off, in a tool's dialog. */
    data object TurnOff : AgentInRoomEvent

    data object DismissDialog : AgentInRoomEvent
}
