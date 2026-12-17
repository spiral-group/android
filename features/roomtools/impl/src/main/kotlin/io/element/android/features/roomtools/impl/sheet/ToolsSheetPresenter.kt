/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.sheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.roomtools.api.RoomToolsWriter
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.impl.common.RoomPeople
import io.element.android.features.roomtools.impl.common.offered
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowTap
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsAsState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.ui.model.powerLevelOf
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/** Where the chat's tools lead. */
interface ToolsSheetNavigator {
    /** [toolId] for an edit. */
    fun openForm(agentId: AgentId, kind: RoomToolKind, toolId: String?)
    fun openKinds(agentId: AgentId)
    fun openDetail(agentId: AgentId, key: String)
    fun openAddAgent()
    fun openProfile(userId: UserId)
}

@AssistedInject
class ToolsSheetPresenter(
    @Assisted private val navigator: ToolsSheetNavigator,
    private val room: JoinedRoom,
    private val matrixClient: MatrixClient,
    private val store: AgentsStore,
    private val writer: RoomToolsWriter,
    private val rules: RoomToolsRules,
) : Presenter<ToolsSheetState> {
    @AssistedFactory
    fun interface Factory {
        fun create(navigator: ToolsSheetNavigator): ToolsSheetPresenter
    }

    @Composable
    override fun present(): ToolsSheetState {
        val coroutineScope = rememberCoroutineScope()
        val resource = remember { AgentsResource.RoomTools(room.roomId) }
        val read by store.collectShown(resource)
        val roomInfo by room.roomInfoFlow.collectAsState()
        val members by room.membersStateFlow.collectAsState()
        val canKick by room.permissionsAsState(false) { it.canOwnUserKick() }
        // As the room's member list decides its Invite (Element's `RoomMemberListPresenter`)
        val canInvite by room.permissionsAsState(false) { it.canOwnUserInvite() }
        var removing by remember { mutableStateOf<AgentId?>(null) }
        var removingUser by remember { mutableStateOf<UserId?>(null) }
        var dialog by remember { mutableStateOf<SheetDialog?>(null) }

        // Each time the sheet shows, also back from a form: others' agents never come on the person's stream
        LaunchedEffect(Unit) {
            store.refresh(resource)
            room.updateMembers()
        }

        val held = read.valueOrNull()
        val ownAgents = held?.agents?.filter { it.isMine }.orEmpty()
        val catalogs = HashMap<AgentId, AgentsRead<ToolCatalog>>()
        val joining = HashSet<AgentId>()
        ownAgents.forEach { agent ->
            key(agent.agentId) {
                val catalogResource = remember { AgentsResource.ToolsCatalog(agent.agentId, room.roomId) }
                val catalog by store.collectShown(catalogResource)
                val isJoining by remember { store.isWaitingForTheAgent(catalogResource) }.collectAsState()
                catalogs[agent.agentId] = catalog
                if (isJoining) joining += agent.agentId
            }
        }
        val ownUserIds = ownAgents.mapNotNull { it.userId }
        val isOwnersChat by produceState(emptyMap<UserId, Boolean?>(), ownUserIds) {
            // No chat with the agent at all is an answer; only a failed lookup is unknown
            value = ownUserIds.associateWith { userId -> matrixClient.findDM(userId).fold(onSuccess = { it == room.roomId }, onFailure = { null }) }
        }

        val pending = pendingAgents(members)
        val people = RoomPeople.of(members)
        val removal = MemberRemoval(
            canKick = canKick,
            isDm = roomInfo.isDm,
            ownPowerLevel = roomInfo.powerLevelOf(room.sessionId),
            powerLevelOf = roomInfo::powerLevelOf,
        )
        val content = content(rules, read, catalogs, people, isOwnersChat, removal, pending, joining)

        fun onEvent(event: ToolsSheetEvent) {
            when (event) {
                ToolsSheetEvent.Retry -> coroutineScope.launch { store.reread(resource) }
                is ToolsSheetEvent.RetryCatalog -> coroutineScope.launch { store.reread(AgentsResource.ToolsCatalog(event.agentId, room.roomId)) }
                is ToolsSheetEvent.OpenTool -> held?.let { dialog = openTool(it, event.agentId, event.key, catalogs[event.agentId]?.valueOrNull()) }
                is ToolsSheetEvent.OpenKind -> navigator.openForm(event.agentId, event.kind, toolId = null)
                is ToolsSheetEvent.OpenKinds -> navigator.openKinds(event.agentId)
                // Asked again of the rights, not only of the row: they may have changed since it was drawn
                ToolsSheetEvent.AddAgent -> if (canInvite) navigator.openAddAgent()
                is ToolsSheetEvent.OpenProfile -> navigator.openProfile(event.userId)
                is ToolsSheetEvent.AskRemove -> if (removing == null) {
                    held?.agent(event.agentId)?.let { dialog = SheetDialog.ConfirmRemove(it.agentId, it.displayName) }
                }
                // Asked again of the rule, not only of the row: the rights or the member may have changed since it was drawn
                is ToolsSheetEvent.AskRemoveFromChat -> if (removing == null && removingUser == null && removal.allows(people.member(event.userId))) {
                    (content as? SheetContent.Loaded)?.removableFromChat(event.userId)?.let { dialog = it }
                }
                ToolsSheetEvent.ConfirmRemoveFromChat -> (dialog as? SheetDialog.ConfirmRemoveFromChat)?.let { confirm ->
                    dialog = null
                    removingUser = confirm.userId
                    coroutineScope.launch {
                        // A kick, or an invite revoked, from the person's own client, as Element's member actions are
                        room.kickUser(confirm.userId).fold(
                            onSuccess = {
                                room.updateMembers()
                                store.reread(resource)
                            },
                            onFailure = { dialog = SheetDialog.RemoveFromChatFailed(confirm.userId) },
                        )
                        removingUser = null
                    }
                }
                ToolsSheetEvent.ConfirmRemove -> (dialog as? SheetDialog.ConfirmRemove)?.let { confirm ->
                    dialog = null
                    removing = confirm.agentId
                    coroutineScope.launch {
                        val hasLeft = writer.removeAgent(confirm.agentId, room.roomId)
                        removing = null
                        if (!hasLeft) dialog = SheetDialog.RemoveFailed(confirm.agentId)
                    }
                }
                ToolsSheetEvent.TurnOff -> dialog?.toolId()?.let { toolId ->
                    val agentId = dialog?.agentId ?: return
                    dialog = null
                    coroutineScope.launch {
                        val result = writer.turnOff(agentId, room.roomId, toolId)
                        if (result is ToolWriteResult.Refused) dialog = SheetDialog.TurnOffFailed(agentId, result.error)
                    }
                }
                ToolsSheetEvent.DismissDialog -> dialog = null
            }
        }

        return ToolsSheetState(
            roomName = roomInfo.name,
            content = content,
            // Hidden from someone the room doesn't let invite, as Element hides Invite; both apps (staging day 2026-12-10, D1)
            canAddAgent = canInvite,
            removingAgentId = removing,
            removingUserId = removingUser,
            dialog = dialog,
            eventSink = ::onEvent,
        )
    }

    /**
     * This server's agents invited to the room, with whose each is (operator, 2026-12-04; iOS the same): the platform's read has only
     * joined ones. Whose is asked only after the person's agents were read again, as iOS's `AssistantInvite` does, so that spaces
     * read before an agent existed never show the person's own as someone else's; until then it isn't listed. An agent invited while
     * the sheet is open (made on another device meanwhile) waits for one more read, as the last one may predate it.
     */
    @Composable
    private fun pendingAgents(members: RoomMembersState): List<Pair<RoomMember, AgentOwnership>> {
        val invited = remember(members) {
            members.roomMembers().orEmpty().filter {
                it.membership == RoomMembershipState.INVITE && SpiralAgentId.isLocalAgent(it.userId.value, room.sessionId.value)
            }
        }
        val hasInvited = invited.isNotEmpty()
        val invitedIds = remember(invited) { invited.map { it.userId }.toSet() }
        // The invited agents a read of the person's agents, made after they were invited, has already answered for
        var readFor by remember { mutableStateOf(emptySet<UserId>()) }
        DisposableEffect(hasInvited) {
            val shown = if (hasInvited) store.show(AgentsResource.Spaces) else null
            onDispose { shown?.close() }
        }
        LaunchedEffect(invitedIds) {
            val covered = readFor
            if (!covered.containsAll(invitedIds)) {
                store.reread(AgentsResource.Spaces)
                readFor = covered + invitedIds
            }
        }
        val result = ArrayList<Pair<RoomMember, AgentOwnership>>()
        invited.forEach { member ->
            key(member.userId) {
                val ownership by remember(member.userId) { store.ownership(member.userId) }.collectAsState(AgentOwnership.Unknown(isReading = true))
                if (member.userId in readFor) result += member to ownership
            }
        }
        return result
    }

    /** What a tap on a tool's row does (W6 § 4.1): a dialog, or a screen and none. */
    private fun openTool(read: RoomToolsRead, agentId: AgentId, key: String, catalog: ToolCatalog?): SheetDialog? {
        val agent = read.agent(agentId) ?: return null
        val tool = read.tool(agentId, key) ?: return null
        val toolId = tool.id
        return when (val tap = rules.toolTap(tool, agent.isMine, catalog?.availableToolKinds)) {
            is ToolRowTap.EditForm -> null.also { navigator.openForm(agentId, tap.kind, toolId) }
            ToolRowTap.Detail -> null.also { navigator.openDetail(agentId, key) }
            ToolRowTap.UnavailableDialog -> toolId?.let { SheetDialog.Unavailable(agentId, it) }
            ToolRowTap.NeedsUpdateDialog -> toolId?.let { SheetDialog.NeedsUpdate(agentId, it) }
            ToolRowTap.NotEditableHereDialog -> toolId?.let { SheetDialog.NotEditableHere(agentId, it) }
            // Not in this version (AD38): only off
            ToolRowTap.CallTranslation -> toolId?.let { SheetDialog.CallTranslationLater(agentId, it) }
        }
    }
}

private fun SheetDialog.toolId(): String? = when (this) {
    is SheetDialog.Unavailable -> toolId
    is SheetDialog.NeedsUpdate -> toolId
    is SheetDialog.NotEditableHere -> toolId
    is SheetDialog.CallTranslationLater -> toolId
    is SheetDialog.ConfirmRemove, is SheetDialog.RemoveFailed, is SheetDialog.TurnOffFailed, is SheetDialog.ConfirmRemoveFromChat,
    is SheetDialog.RemoveFromChatFailed -> null
}

/**
 * Whether the person may remove an agent from the chat, as the member kick sheet decides (iOS the same): they may kick ([canKick]),
 * their power level is above the agent's ([powerLevelOf] counts a privileged creator as above everyone), and it is joined or
 * invited. Never in a direct chat: its other side is the agent.
 */
internal class MemberRemoval(
    private val canKick: Boolean,
    private val isDm: Boolean,
    private val ownPowerLevel: Long,
    private val powerLevelOf: (UserId) -> Long,
) {
    fun allows(member: RoomMember?): Boolean = canKick &&
        !isDm &&
        member != null &&
        (member.membership == RoomMembershipState.JOIN || member.membership == RoomMembershipState.INVITE) &&
        ownPowerLevel > powerLevelOf(member.userId)

    companion object {
        val NONE = MemberRemoval(canKick = false, isDm = false, ownPowerLevel = 0, powerLevelOf = { 0 })
    }
}

/** The question for «Remove from chat» of [userId], when a row offers it. */
private fun SheetContent.Loaded.removableFromChat(userId: UserId): SheetDialog.ConfirmRemoveFromChat? {
    others.firstOrNull { it.canRemove && it.agent.userId == userId }?.let { return SheetDialog.ConfirmRemoveFromChat(userId, it.agent.name, isPending = false) }
    return (yoursPending + othersPending).firstOrNull { it.canRemove && it.userId == userId }
        ?.let { SheetDialog.ConfirmRemoveFromChat(userId, it.name, isPending = true) }
}

internal fun content(
    rules: RoomToolsRules,
    read: AgentsRead<RoomToolsRead>,
    catalogs: Map<AgentId, AgentsRead<ToolCatalog>>,
    people: RoomPeople,
    isOwnersChat: Map<UserId, Boolean?>,
    removal: MemberRemoval = MemberRemoval.NONE,
    pending: List<Pair<RoomMember, AgentOwnership>> = emptyList(),
    joining: Set<AgentId> = emptySet(),
): SheetContent = when (read) {
    AgentsRead.Loading -> SheetContent.Loading
    is AgentsRead.Failed -> SheetContent.Failed
    is AgentsRead.Loaded -> {
        val agents = read.value.agents
        SheetContent.Loaded(
            yours = agents.filter { it.isMine }.map { agent ->
                val catalog = catalogs[agent.agentId]
                OwnAgentGroup(
                    agent = agent.header(people),
                    // Unknown is no: the owner's own chat with the agent keeps it; so is an agent whose id isn't a Matrix id, whose chat can't be looked up
                    canRemove = isOwnersChat[agent.userId] == false,
                    tools = agent.rows { tool -> rules.ownToolRow(tool, catalog?.valueOrNull()?.availableToolKinds) },
                    add = addRows(rules, agent, catalog, isJoining = agent.agentId in joining),
                )
            }.toImmutableList(),
            others = agents.mapNotNull { agent ->
                val canRemove = !agent.isMine && removal.allows(people.member(agent.userId))
                // Others' agents without tools are listed only for someone who may remove them
                if (agent.isMine || agent.tools.isEmpty() && !canRemove) return@mapNotNull null
                OtherAgentGroup(
                    agent = agent.header(people),
                    ownerName = agent.ownerMatrixUserId?.let(people::name),
                    tools = agent.rows { rules.othersToolRow(it) },
                    canRemove = canRemove,
                )
            }.toImmutableList(),
            // An invite the platform's read already has as joined is that row's
            yoursPending = pending.pendingRows(agents, people, removal) { it is AgentOwnership.Own },
            // Someone else's invite only for someone who may revoke it; whose it is unknown, none
            othersPending = pending.pendingRows(agents, people, removal) { it == AgentOwnership.SomeoneElses }.filter { it.canRemove }.toImmutableList(),
        )
    }
}

private fun List<Pair<RoomMember, AgentOwnership>>.pendingRows(
    joined: List<RoomToolsAgent>,
    people: RoomPeople,
    removal: MemberRemoval,
    whose: (AgentOwnership) -> Boolean,
) = filter { (member, ownership) -> whose(ownership) && joined.none { it.userId == member.userId } }
    .map { (member, _) -> PendingAgent(member.userId, people.name(member.userId), member.avatarUrl, canRemove = removal.allows(member)) }
    .toImmutableList()

private fun RoomToolsAgent.header(people: RoomPeople) = AgentHeader(agentId, matrixUserId, displayName, people.avatarUrl(userId))

private fun RoomToolsAgent.rows(row: (RoomTool) -> ToolRow) = tools.map { tool -> ToolRowItem(tool.rowKey, tool.toolKind, row(tool)) }.toImmutableList()

private fun addRows(rules: RoomToolsRules, agent: RoomToolsAgent, catalog: AgentsRead<ToolCatalog>?, isJoining: Boolean): AddRows = when {
    agent.tools.isNotEmpty() -> AddRows.AddTool
    else -> when (catalog) {
        null, AgentsRead.Loading -> if (isJoining) AddRows.CatalogJoining else AddRows.CatalogLoading
        is AgentsRead.Failed -> AddRows.CatalogFailed
        is AgentsRead.Loaded -> rules.offered(catalog.value).let { AddRows.Quick(it.quick.toImmutableList(), it.hasMoreThanQuick) }
    }
}
