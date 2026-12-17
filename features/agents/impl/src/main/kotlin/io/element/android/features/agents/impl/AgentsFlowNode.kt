/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.navmodel.backstack.operation.singleTop
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.agents.api.AgentsEntryPoint
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.agents.impl.activity.AgentActivityNode
import io.element.android.features.agents.impl.approval.ApprovalNode
import io.element.android.features.agents.impl.blocked.AgentBlockedNode
import io.element.android.features.agents.impl.chats.AgentChatListNode
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.features.agents.impl.detail.AgentDetailNode
import io.element.android.features.agents.impl.detail.AgentPageTarget
import io.element.android.features.agents.impl.edit.AgentEditNode
import io.element.android.features.agents.impl.hub.NotificationsHubNode
import io.element.android.features.agents.impl.inroom.AgentInRoomNode
import io.element.android.features.agents.impl.settings.AgentSettingsNode
import io.element.android.features.agents.impl.usage.AgentUsageNode
import io.element.android.features.agents.impl.verification.VerificationNode
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.RoomToolsEntryPoint
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.roomselect.api.RoomSelectEntryPoint
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.parcelize.Parcelize

/** The screens of the Agents tab over Home. Their root is where they were opened; Back from it returns to the tab. */
@ContributesNode(SessionScope::class)
@AssistedInject
class AgentsFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val matrixClient: MatrixClient,
    private val roomSelectEntryPoint: RoomSelectEntryPoint,
    private val roomToolsEntryPoint: RoomToolsEntryPoint,
) : BaseFlowNode<AgentsFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = plugins.filterIsInstance<AgentsInitialTarget>().first().toBackStack().first(),
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    private val callback: AgentsEntryPoint.Callback = callback()

    init {
        // What lies over the root, once: a restored stack has it already
        if (buildContext.savedStateMap == null) {
            plugins.filterIsInstance<AgentsInitialTarget>().first().toBackStack().drop(1).forEach { backstack.push(it) }
        }
    }

    sealed interface NavTarget : Parcelable {
        /** What waits for the person. */
        @Parcelize
        data object Hub : NavTarget

        /** A card the owner decides. */
        @Parcelize
        data class Approval(val id: ApprovalId) : NavTarget

        @Parcelize
        data class Agent(val agentId: AgentId) : NavTarget

        @Parcelize
        data class Edit(val agentId: AgentId) : NavTarget

        @Parcelize
        data class Settings(val agentId: AgentId, val section: AgentSettingsSection) : NavTarget

        @Parcelize
        data class Activity(val agentId: AgentId, val filter: ActivityFilter) : NavTarget

        @Parcelize
        data class Usage(val agentId: AgentId) : NavTarget

        @Parcelize
        data class Blocked(val agentId: AgentId) : NavTarget

        @Parcelize
        data class Chats(val agentId: AgentId) : NavTarget

        @Parcelize
        data class Verification(val id: VerificationId) : NavTarget

        @Parcelize
        data class InRoom(val agentId: AgentId, val roomId: RoomId) : NavTarget

        /** The agent's tools in one chat (G3): the kinds, or a tool's form. */
        @Parcelize
        data class Tools(val target: AgentToolsTarget) : NavTarget

        /** The person's chats to add the agent to. */
        @Parcelize
        data class AddToChat(val agentId: AgentId, val agentUserId: UserId, val excludedRoomIds: List<RoomId>) : NavTarget
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Hub -> createNode<NotificationsHubNode>(buildContext, listOf(hubCallback()))
        is NavTarget.Approval -> createNode<ApprovalNode>(buildContext, listOf(ApprovalNode.Inputs(navTarget.id)))
        is NavTarget.Agent -> createNode<AgentDetailNode>(
            buildContext,
            listOf(AgentDetailNode.Inputs(navTarget.agentId), agentPageCallback(navTarget.agentId)),
        )
        is NavTarget.Edit -> createNode<AgentEditNode>(buildContext, listOf(AgentEditNode.Inputs(navTarget.agentId)))
        is NavTarget.Settings -> createNode<AgentSettingsNode>(buildContext, listOf(AgentSettingsNode.Inputs(navTarget.agentId, navTarget.section)))
        is NavTarget.Activity -> createNode<AgentActivityNode>(
            buildContext,
            listOf(
                AgentActivityNode.Inputs(navTarget.agentId, navTarget.filter),
                object : AgentActivityNode.Callback {
                    override fun openApproval(id: ApprovalId) = backstack.openApproval(id)

                    override fun openRoom(roomId: RoomId) = callback.openRoom(roomId)
                },
            ),
        )
        is NavTarget.Usage -> createNode<AgentUsageNode>(buildContext, listOf(AgentUsageNode.Inputs(navTarget.agentId)))
        is NavTarget.Blocked -> createNode<AgentBlockedNode>(buildContext, listOf(AgentBlockedNode.Inputs(navTarget.agentId)))
        is NavTarget.Chats -> createNode<AgentChatListNode>(
            buildContext,
            listOf(
                AgentChatListNode.Inputs(navTarget.agentId),
                object : AgentChatListNode.Callback {
                    override fun openChat(roomId: RoomId) {
                        backstack.push(NavTarget.InRoom(navTarget.agentId, roomId))
                    }
                },
            ),
        )
        is NavTarget.Verification -> createNode<VerificationNode>(buildContext, listOf(VerificationNode.Inputs(navTarget.id)))
        is NavTarget.InRoom -> createNode<AgentInRoomNode>(
            buildContext,
            listOf(
                AgentInRoomNode.Inputs(navTarget.agentId, navTarget.roomId),
                object : AgentInRoomNode.Callback {
                    override fun openChat(roomId: RoomId) = callback.openRoom(roomId)

                    override fun openTools(target: AgentToolsTarget) = backstack.push(NavTarget.Tools(target))
                },
            ),
        )
        is NavTarget.Tools -> roomToolsEntryPoint.createAgentToolsNode(this, buildContext, navTarget.target)
        is NavTarget.AddToChat -> addToChatPicker(navTarget, buildContext)
    }

    private fun addToChatPicker(navTarget: NavTarget.AddToChat, buildContext: BuildContext): Node {
        val filter = RoomSelectFilter.AddAgent(agentUserId = navTarget.agentUserId, excludedRoomIds = navTarget.excludedRoomIds.toSet())
        val params = RoomSelectEntryPoint.Params(
            sessionId = matrixClient.sessionId,
            mode = RoomSelectMode.Spiral(
                titleRes = SpiralStrings.action_add_agent_to_chat,
                confirmRes = SpiralStrings.action_add_agent_to_chat,
                filter = filter,
            ),
            maxNumberOfRooms = 1,
        )
        val callback = object : RoomSelectEntryPoint.Callback {
            override fun onRoomSelected(sessionId: SessionId, roomIds: List<RoomId>) {
                backstack.pop()
                val roomId = roomIds.firstOrNull() ?: return
                (childNode(NavTarget.Agent(navTarget.agentId)) as? AgentDetailNode)?.onRoomPicked(roomId)
            }

            override fun onCancel() {
                backstack.pop()
            }

            // Only the share picker switches accounts
            override fun onSessionVerificationRequired(sessionId: SessionId) = Unit
        }
        return roomSelectEntryPoint.createNode(this, buildContext, params, callback)
    }

    private fun hubCallback() = object : NotificationsHubNode.Callback {
        override fun openApproval(id: ApprovalId) = backstack.openApproval(id)

        override fun openVerification(id: VerificationId) {
            backstack.push(NavTarget.Verification(id))
        }

        override fun openRoom(roomId: RoomId) = callback.openRoom(roomId)

        override fun openPeopleSettings(agentId: AgentId) {
            backstack.push(NavTarget.Settings(agentId, AgentSettingsSection.People))
        }
    }

    private fun agentPageCallback(agentId: AgentId) = object : AgentDetailNode.Callback {
        override fun open(target: AgentPageTarget) {
            backstack.push(target.toNavTarget(agentId))
        }

        override fun openRoom(roomId: RoomId) = callback.openRoom(roomId)

        override fun openAddToChatPicker(filter: RoomSelectFilter.AddAgent) {
            backstack.push(NavTarget.AddToChat(agentId, filter.agentUserId, filter.excludedRoomIds.toList()))
        }
    }

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView(modifier)
    }
}

internal fun AgentPageTarget.toNavTarget(agentId: AgentId): AgentsFlowNode.NavTarget = when (this) {
    AgentPageTarget.Edit -> AgentsFlowNode.NavTarget.Edit(agentId)
    is AgentPageTarget.Settings -> AgentsFlowNode.NavTarget.Settings(agentId, section)
    is AgentPageTarget.Activity -> AgentsFlowNode.NavTarget.Activity(agentId, filter)
    AgentPageTarget.Usage -> AgentsFlowNode.NavTarget.Usage(agentId)
    AgentPageTarget.Blocked -> AgentsFlowNode.NavTarget.Blocked(agentId)
    is AgentPageTarget.Verification -> AgentsFlowNode.NavTarget.Verification(id)
    is AgentPageTarget.InRoom -> AgentsFlowNode.NavTarget.InRoom(agentId, roomId)
}

/** The screens a way in opens, the root first. */
internal fun AgentsInitialTarget.toBackStack(): List<AgentsFlowNode.NavTarget> = when (this) {
    AgentsInitialTarget.Hub -> listOf(AgentsFlowNode.NavTarget.Hub)
    is AgentsInitialTarget.Agent -> listOf(AgentsFlowNode.NavTarget.Agent(agentId))
    is AgentsInitialTarget.Chats -> listOf(AgentsFlowNode.NavTarget.Chats(agentId))
    is AgentsInitialTarget.Usage -> listOf(AgentsFlowNode.NavTarget.Usage(agentId))
    is AgentsInitialTarget.Approval -> listOfNotNull(AgentsFlowNode.NavTarget.Hub.takeIf { viaHub }, AgentsFlowNode.NavTarget.Approval(id))
    is AgentsInitialTarget.Activity -> listOf(AgentsFlowNode.NavTarget.Activity(agentId, ActivityFilter.All))
    // Straight to it, with nothing under it (W5 § 7)
    is AgentsInitialTarget.Verification -> listOf(AgentsFlowNode.NavTarget.Verification(id))
}

/** One card in the stack: the same one opened again is the one there, with what is above it gone; another takes its place. */
internal fun BackStack<AgentsFlowNode.NavTarget>.openApproval(id: ApprovalId) = singleTop(AgentsFlowNode.NavTarget.Approval(id))
