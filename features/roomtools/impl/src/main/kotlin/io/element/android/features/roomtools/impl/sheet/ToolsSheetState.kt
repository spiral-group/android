/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.sheet

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.toUserIdOrNull
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** The chat's tools (W6 § 4.1). "Add agent" is at the bottom in every state, for someone who may invite ([canAddAgent]). */
@Immutable
data class ToolsSheetState(
    val roomName: String?,
    val content: SheetContent,
    /** «Add agent» invites the agent from the person's own client, so it is offered only to someone the room lets invite. */
    val canAddAgent: Boolean,
    /** One removal at a time: its agent shows a spinner instead of ⋯. */
    val removingAgentId: AgentId?,
    /** The same for «Remove from chat», a kick or an invite revoked, by the agent's Matrix id. */
    val removingUserId: UserId?,
    val dialog: SheetDialog?,
    val eventSink: (ToolsSheetEvent) -> Unit,
)

@Immutable
sealed interface SheetContent {
    /** Nothing held and no answer yet: placeholders, at their final size, after the delay. */
    data object Loading : SheetContent

    /** Nothing held and the read failed: never "no tools". */
    data object Failed : SheetContent

    /**
     * Also when a later read failed: what is held stays. The platform's read has only joined agents; the invited ones come from the
     * room's members, [yoursPending] and [othersPending].
     */
    data class Loaded(
        val yours: ImmutableList<OwnAgentGroup>,
        val others: ImmutableList<OtherAgentGroup>,
        val yoursPending: ImmutableList<PendingAgent> = persistentListOf(),
        val othersPending: ImmutableList<PendingAgent> = persistentListOf(),
    ) : SheetContent
}

@Immutable
data class AgentHeader(
    val agentId: AgentId,
    /** As the platform sent it; also when it isn't a Matrix id, when the row stays without a profile or «Remove from chat». */
    val matrixUserId: String,
    val name: String,
    val avatarUrl: String?,
) {
    /** Null when [matrixUserId] isn't a Matrix id. */
    val userId: UserId? get() = matrixUserId.toUserIdOrNull()
}

@Immutable
data class OwnAgentGroup(
    val agent: AgentHeader,
    /** Not in the owner's own chat with the agent, nor while that is unknown. */
    val canRemove: Boolean,
    val tools: ImmutableList<ToolRowItem>,
    val add: AddRows,
)

@Immutable
data class OtherAgentGroup(
    val agent: AgentHeader,
    /** The owner's name in the room, else from the MXID; null for a company agent. */
    val ownerName: String?,
    val tools: ImmutableList<ToolRowItem>,
    /**
     * «Remove from chat» for someone who may remove it as any member (operator, 2026-12-04): they may kick in this room and outrank it,
     * and it is joined or invited. Such an agent is listed even without tools, so that it can be removed.
     */
    val canRemove: Boolean = false,
)

/**
 * An agent of this server invited to the room and not joined yet, «Pending» (iOS the same). The person's own is listed for them; someone
 * else's only to someone who may revoke its invite. [canRemove]: «Remove from chat», which revokes the invite.
 */
@Immutable
data class PendingAgent(
    val userId: UserId,
    val name: String,
    val avatarUrl: String?,
    val canRemove: Boolean,
)

@Immutable
data class ToolRowItem(
    /** The row's identity in the read (W6 § 2.1). */
    val key: String,
    val kind: RoomToolKind?,
    val row: ToolRow,
)

/** What follows an own agent's tools. */
@Immutable
sealed interface AddRows {
    /** It has tools: one row to all kinds. */
    data object AddTool : AddRows

    data object CatalogLoading : AddRows

    /** The platform waits for the agent to join the chat (a just-added one): a line with a spinner in the loading rows' place. */
    data object CatalogJoining : AddRows

    /** Retry reads that catalog only. */
    data object CatalogFailed : AddRows

    /** No tools yet: up to two kinds, and "All tools" when more are offered. */
    data class Quick(val kinds: ImmutableList<RoomToolKind>, val hasMore: Boolean) : AddRows
}

@Immutable
sealed interface SheetDialog {
    /** The platform's id of the agent; null for «Remove from chat», which acts on its Matrix id. */
    val agentId: AgentId?

    /** On, but it can't fire for this agent here: only off. */
    data class Unavailable(override val agentId: AgentId, val toolId: String) : SheetDialog

    /** Its trigger or scope is newer than this build: an edit would overwrite what the person never saw. */
    data class NeedsUpdate(override val agentId: AgentId, val toolId: String) : SheetDialog

    /** The form can't say how it is set (a trigger of the other moment, a call tool for some speakers only), and no update helps: only off. */
    data class NotEditableHere(override val agentId: AgentId, val toolId: String) : SheetDialog

    /** Call translation isn't in this version (AD38); one armed on another device can be turned off. */
    data class CallTranslationLater(override val agentId: AgentId, val toolId: String) : SheetDialog

    data class ConfirmRemove(override val agentId: AgentId, val name: String) : SheetDialog

    data class RemoveFailed(override val agentId: AgentId) : SheetDialog

    /**
     * Removed by the person's own client as a member is (ADR-0082: the platform never acts as an admin): someone else's joined agent, or
     * a pending invite ([isPending]: the question says the invite is cancelled, as nothing of the agent ran here).
     */
    data class ConfirmRemoveFromChat(val userId: UserId, val name: String, val isPending: Boolean) : SheetDialog {
        override val agentId: AgentId? = null
    }

    data class RemoveFromChatFailed(val userId: UserId) : SheetDialog {
        override val agentId: AgentId? = null
    }

    data class TurnOffFailed(override val agentId: AgentId, val error: ToolWriteError) : SheetDialog
}

sealed interface ToolsSheetEvent {
    data object Retry : ToolsSheetEvent
    data class RetryCatalog(val agentId: AgentId) : ToolsSheetEvent
    data class OpenTool(val agentId: AgentId, val key: String) : ToolsSheetEvent
    data class OpenKind(val agentId: AgentId, val kind: RoomToolKind) : ToolsSheetEvent
    data class OpenKinds(val agentId: AgentId) : ToolsSheetEvent
    data object AddAgent : ToolsSheetEvent
    data class OpenProfile(val userId: UserId) : ToolsSheetEvent
    data class AskRemove(val agentId: AgentId) : ToolsSheetEvent
    data object ConfirmRemove : ToolsSheetEvent

    /** Someone else's agent or a pending invite, for a person who may remove it ([OtherAgentGroup.canRemove], [PendingAgent.canRemove]). */
    data class AskRemoveFromChat(val userId: UserId) : ToolsSheetEvent
    data object ConfirmRemoveFromChat : ToolsSheetEvent

    /** From a tool's dialog. */
    data object TurnOff : ToolsSheetEvent
    data object DismissDialog : ToolsSheetEvent
}
