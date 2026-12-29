/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.common.RoomOnDevice
import io.element.android.features.agents.impl.common.rememberRoomsOnDeviceOrNull
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.RoomToolsWriter
import io.element.android.features.roomtools.api.ToolEdit
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.rules.agentRoomTitle
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.api.tools.ToolRowTap
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

interface AgentInRoomNavigator {
    fun openChat(roomId: RoomId)

    /** The agent's tools here: the kinds, or a tool's form. The page reads again when it shows next. */
    fun openTools(target: AgentToolsTarget)

    fun close()
}

/** Whether this chat is the owner's own with the agent, as this device knows it. */
private sealed interface OwnerDm {
    data object Unread : OwnerDm

    /** [roomId] `null`: the owner has none with the agent. */
    data class Read(val roomId: RoomId?) : OwnerDm

    /** The lookup failed: this could be it, so the agent isn't offered to be taken out (A20 does the same). */
    data object Unknown : OwnerDm
}

@AssistedInject
class AgentInRoomPresenter(
    @Assisted private val agentId: AgentId,
    @Assisted private val roomId: RoomId,
    @Assisted private val navigator: AgentInRoomNavigator,
    private val store: AgentsStore,
    private val repository: AgentsRepository,
    private val matrixClient: MatrixClient,
    private val writer: RoomToolsWriter,
    private val rules: RoomToolsRules,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : Presenter<AgentInRoomState> {
    /** The rows were drawn from the room's own read once: back on the page, they stay while it reads again. */
    private var hasReadToolLines = false

    /** The tools' screens were opened: back on the page, the agent's chats are read again, a tool added or turned off there. */
    private var isBackFromTools = false

    /**
     * The tool whose form was opened: back on the page, its row waits and nothing else can be tapped until the agent's chats were read
     * again, as after a turn off in its dialog. Turned off in the form, it is still in the page's read until then, and a tap on it
     * couldn't open it.
     */
    private var formToolId: String? = null

    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId, roomId: RoomId, navigator: AgentInRoomNavigator): AgentInRoomPresenter
    }

    @Composable
    override fun present(): AgentInRoomState {
        val coroutineScope = rememberCoroutineScope()
        val resource = remember { AgentsResource.Agent(agentId) }
        val agent by store.collectShown(resource)
        val toolsResource = remember { AgentsResource.RoomTools(roomId) }
        val catalogResource = remember { AgentsResource.ToolsCatalog(agentId, roomId) }
        val hasTools = agent.valueOrNull()?.rooms?.firstOrNull { it.roomId == roomId }?.tools.orEmpty().isNotEmpty()
        // Only a chat with tools reads them (iOS the same): their words, and what a tap opens
        val roomTools by store.collectShown(toolsResource, isVisible = hasTools)
        val catalog by store.collectShown(catalogResource, isVisible = hasTools)
        var hasToolLines by remember { mutableStateOf(hasReadToolLines) }
        var openingToolId by remember { mutableStateOf(formToolId) }
        var dialog by remember { mutableStateOf<AgentToolDialog?>(null) }
        val rooms = rememberRoomsOnDeviceOrNull(matrixClient)
        val agentUserId = agent.valueOrNull()?.detail?.userId
        val ownerDm by produceState<OwnerDm>(OwnerDm.Unread, agentUserId) {
            if (agentUserId != null) {
                value = matrixClient.findDM(agentUserId).fold(onSuccess = { OwnerDm.Read(it) }, onFailure = { OwnerDm.Unknown })
            }
        }
        var remove by remember { mutableStateOf<AgentInRoomRemove>(AgentInRoomRemove.Idle) }
        // The agent's chats read again after a tool changed, past a moment: the rows are placeholders until it answers
        var isRereadingTools by remember { mutableStateOf(false) }
        // Two may overlap (back from Add a tool, then a turn off before it answered): the placeholders go when the last one answered
        val rereadsInFlight = remember { intArrayOf(0) }

        /**
         * The agent's chats read again after a tool turned off or its form closed. On a slow network that read takes seconds while the
         * rows wait, the turned off one perhaps gone already: past [WORKING_AFTER_MS] they are placeholders of their final size, so the
         * page shows it works rather than look frozen; a quick read never shows them.
         */
        suspend fun rereadAfterToolChange() = coroutineScope {
            rereadsInFlight[0]++
            val working = launch {
                delay(WORKING_AFTER_MS)
                isRereadingTools = true
            }
            try {
                store.reread(resource)
            } finally {
                working.cancel()
                rereadsInFlight[0]--
                if (rereadsInFlight[0] == 0) isRereadingTools = false
            }
        }

        // The room's own read and its catalog, side by side, each time the page shows: the rows are drawn once both answered
        LaunchedEffect(hasTools) {
            if (hasTools) {
                readTools(toolsResource, catalogResource)
                hasReadToolLines = true
                hasToolLines = true
            }
        }
        LaunchedEffect(Unit) {
            if (isBackFromTools) {
                rereadAfterToolChange()
                // Only once it answered: a page left meanwhile, into the chat, reads again when it shows next, its row still waiting
                isBackFromTools = false
                if (formToolId != null) {
                    formToolId = null
                    openingToolId = null
                }
            }
        }

        val content = content(agent, rooms, ownerDm, roomTools, catalog, isLoadingTools = !hasToolLines, isRereadingTools = isRereadingTools)

        // Out of this chat, or the agent is gone: nothing here to show
        LaunchedEffect(content) {
            if (content == AgentInRoomContent.Gone && remove != AgentInRoomRemove.Removing) navigator.close()
        }

        fun showRemoved(result: AgentsResult<Unit>) {
            when (result) {
                is AgentsResult.Success -> navigator.close()
                is AgentsResult.Failure -> {
                    Timber.w("Couldn't take agent %s out of a chat: %s", agentId.value, result.error::class.simpleName)
                    remove = AgentInRoomRemove.Failed
                }
            }
        }

        fun removeFromRoom() {
            // The session's, as the decisions' are: leaving the page stops neither it nor what is read after it
            val answer = sessionCoroutineScope.async {
                repository.leaveRoom(agentId, roomId).also { result ->
                    if (result is AgentsResult.Success) {
                        listOf(resource, AgentsResource.Spaces).forEach { sessionCoroutineScope.launch { store.reread(it) } }
                    }
                }
            }
            coroutineScope.launch { showRemoved(answer.await()) }
        }

        fun openTools(target: AgentToolsTarget) {
            isBackFromTools = true
            formToolId = target.edit?.toolId
            navigator.openTools(target)
        }

        /** iOS `openTool`: both reads again, then the SDK's word on what the tap opens. */
        fun openTool(toolId: String) {
            openingToolId = toolId
            coroutineScope.launch {
                readTools(toolsResource, catalogResource)
                dialog = when (val tap = tap(toolId, toolsResource, catalogResource)) {
                    is ToolTap.Open -> null.also { openTools(AgentToolsTarget(agentId, roomId, tap.edit)) }
                    is ToolTap.Say -> tap.dialog
                }
                openingToolId = null
            }
        }

        /** Its row waits, and the rest can't be tapped, as for a tap, until the chats are read again. */
        fun turnOff(toolId: String) {
            openingToolId = toolId
            coroutineScope.launch {
                val result = writer.turnOff(agentId, roomId, toolId)
                if (result is ToolWriteResult.Refused) dialog = AgentToolDialog.TurnOffFailed(result.error)
                // Either way the agent's chats are read again: what the server holds now is drawn, a tool turned off drops
                rereadAfterToolChange()
                openingToolId = null
            }
        }

        fun handleEvent(event: AgentInRoomEvent) {
            val canTap = content is AgentInRoomContent.Loaded && openingToolId == null && dialog == null && remove != AgentInRoomRemove.Removing
            when (event) {
                AgentInRoomEvent.OpenChat -> if (content is AgentInRoomContent.Loaded) navigator.openChat(roomId)
                AgentInRoomEvent.Remove -> {
                    val canRemove = (content as? AgentInRoomContent.Loaded)?.canRemove == true
                    // Not while a tool opens or turns off, as no other row is
                    if (canRemove && remove == AgentInRoomRemove.Idle && openingToolId == null) remove = AgentInRoomRemove.Confirming
                }
                // Taken before the request leaves: a second tap finds it on its way
                AgentInRoomEvent.ConfirmRemove -> if (remove == AgentInRoomRemove.Confirming) {
                    remove = AgentInRoomRemove.Removing
                    removeFromRoom()
                }
                AgentInRoomEvent.CancelRemove -> if (remove == AgentInRoomRemove.Confirming || remove == AgentInRoomRemove.Failed) {
                    remove = AgentInRoomRemove.Idle
                }
                AgentInRoomEvent.Retry -> coroutineScope.launch { store.reread(resource) }
                AgentInRoomEvent.AddTool -> if (canTap) openTools(AgentToolsTarget(agentId, roomId, edit = null))
                is AgentInRoomEvent.SelectTool -> if (canTap) openTool(event.toolId)
                AgentInRoomEvent.TurnOff -> dialog?.turnOffToolId()?.let { toolId ->
                    dialog = null
                    turnOff(toolId)
                }
                AgentInRoomEvent.DismissDialog -> dialog = null
            }
        }

        return AgentInRoomState(content = content, remove = remove, openingToolId = openingToolId, dialog = dialog, eventSink = ::handleEvent)
    }

    private suspend fun readTools(tools: AgentsResource.RoomTools, catalog: AgentsResource.ToolsCatalog) = coroutineScope {
        launch { store.reread(tools) }
        launch { store.reread(catalog) }
    }

    /**
     * What a tap on [toolId] opens, from the room's read and its catalog just read again (ToolsSheetPresenter's `openTool`). Only a read
     * that answered now counts (iOS): one that failed again keeps its older value marked stale, which would open a form of old settings.
     * A tool the read doesn't list, or no read, is «Couldn't open this tool»; so is the SDK's read-only page, which a tool of the
     * person's never is. A catalog not read never makes a tool unavailable.
     */
    private fun tap(toolId: String, tools: AgentsResource.RoomTools, catalog: AgentsResource.ToolsCatalog): ToolTap {
        val read = (store.read(tools).value as? AgentsRead.Loaded)?.takeUnless { it.isStale }
        val tool = read?.value?.ownTool(agentId, toolId)
        val id = tool?.id ?: return ToolTap.Say(AgentToolDialog.ToolUnavailable)
        val availableToolKinds = store.read(catalog).value.valueOrNull()?.availableToolKinds
        return when (val tap = rules.toolTap(tool, isMine = true, availableToolKinds = availableToolKinds)) {
            is ToolRowTap.EditForm -> ToolTap.Open(ToolEdit(tap.kind, id))
            ToolRowTap.CallTranslation -> ToolTap.Open(ToolEdit(RoomToolKind.LiveTranslate, id))
            ToolRowTap.UnavailableDialog -> ToolTap.Say(AgentToolDialog.Unavailable(id))
            ToolRowTap.NeedsUpdateDialog -> ToolTap.Say(AgentToolDialog.NeedsUpdate(id))
            ToolRowTap.NotEditableHereDialog -> ToolTap.Say(AgentToolDialog.NotEditableHere(id))
            ToolRowTap.Detail -> ToolTap.Say(AgentToolDialog.ToolUnavailable)
        }
    }

    /** [rooms] is this device's room list, `null` until it was read once. */
    private fun content(
        agent: AgentsRead<AgentPage>,
        rooms: Map<String, RoomOnDevice>?,
        ownerDm: OwnerDm,
        roomTools: AgentsRead<RoomToolsRead>,
        catalog: AgentsRead<ToolCatalog>,
        isLoadingTools: Boolean,
        isRereadingTools: Boolean,
    ): AgentInRoomContent = when (agent) {
        AgentsRead.Loading -> AgentInRoomContent.Loading
        is AgentsRead.Failed -> if (agent.error == AgentsError.NotFound) AgentInRoomContent.Gone else AgentInRoomContent.Failed
        is AgentsRead.Loaded -> {
            val page = agent.value
            val room = page.rooms.firstOrNull { it.roomId == roomId }
            when {
                room == null -> AgentInRoomContent.Gone
                rooms == null || ownerDm == OwnerDm.Unread -> AgentInRoomContent.Loading
                else -> AgentInRoomContent.Loaded(
                    title = agentRoomTitle(
                        roomId = roomId.value,
                        ownerDmId = (ownerDm as? OwnerDm.Read)?.roomId?.value,
                        isDm = room.isDm,
                        agentName = page.detail.displayName,
                        deviceName = rooms[roomId.value]?.name,
                        serverName = room.serverName,
                    ),
                    agentName = page.detail.displayName,
                    tools = toolRows(room.tools, roomTools.valueOrNull(), catalog.valueOrNull()),
                    isLoadingTools = isLoadingTools && room.tools.isNotEmpty(),
                    isRereadingTools = isRereadingTools && room.tools.isNotEmpty(),
                    canRemove = ownerDm is OwnerDm.Read && roomId != ownerDm.roomId,
                )
            }
        }
    }

    /** Each tool in the room's own list's words where the room's read has it, else in the agent's read model's. */
    private fun toolRows(tools: List<AgentRoomTool>, read: RoomToolsRead?, catalog: ToolCatalog?) = tools.map { tool ->
        AgentInRoomTool(tool, read?.ownTool(agentId, tool.id)?.let { rules.ownToolRow(it, catalog?.availableToolKinds) })
    }.toImmutableList()
}

/** How long a read after a tool's change may take before the rows show it works (placeholders, as while loading). */
private const val WORKING_AFTER_MS = 250L

private sealed interface ToolTap {
    data class Open(val edit: ToolEdit) : ToolTap

    data class Say(val dialog: AgentToolDialog) : ToolTap
}

/**
 * The person's own tool [toolId] of [agentId] in the room's read. The agent's read model sends the ids in lower case, the room's read as
 * the server wrote them: the same id either way.
 */
private fun RoomToolsRead.ownTool(agentId: AgentId, toolId: String): RoomTool? =
    agents.firstOrNull { it.agentId == agentId && it.isMine }?.tools?.firstOrNull { it.id.equals(toolId, ignoreCase = true) }

private fun AgentToolDialog.turnOffToolId(): String? = when (this) {
    is AgentToolDialog.Unavailable -> toolId
    is AgentToolDialog.NeedsUpdate -> toolId
    is AgentToolDialog.NotEditableHere -> toolId
    AgentToolDialog.ToolUnavailable, is AgentToolDialog.TurnOffFailed -> null
}
