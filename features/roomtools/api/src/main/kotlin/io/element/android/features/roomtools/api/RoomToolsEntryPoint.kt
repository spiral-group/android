/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.api

import android.os.Parcelable
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.parcelize.Parcelize

/**
 * A chat's tools (W6 § 3), pushed over the room: the chat's tools, adding an agent, a kind's form. Tools are armed and turned off here
 * only, through `/tools` (ADR-0088): no chat surface arms one. The room is the scope's.
 */
interface RoomToolsEntryPoint : FeatureEntryPoint {
    fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: RoomToolsTarget,
        callback: Callback,
    ): Node

    /**
     * The agent's page (G3): one of the person's agents in one chat, which the person may not be in (a visitor's DM). The kinds, or an
     * edit's form; done, the flow closes, back on the page.
     */
    fun createAgentToolsNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: AgentToolsTarget,
    ): Node

    interface Callback : Plugin {
        /** The flow closed itself first; the room shows the profile. */
        fun navigateToProfile(userId: UserId)
    }
}

/** Where the flow opens. Each holds ids only. */
sealed interface RoomToolsTarget : NodeInputs, Parcelable {
    /** The chat's tools. */
    @Parcelize
    data object Sheet : RoomToolsTarget

    /** What an agent of the person's can be given here (A19's way in). */
    @Parcelize
    data class Kinds(val agentId: AgentId) : RoomToolsTarget

    /** A new tool of [kind] for one of the person's agents (A19's way in). */
    @Parcelize
    data class NewTool(val agentId: AgentId, val kind: RoomToolKind) : RoomToolsTarget
}

/** Where the agent's page opens its tools: [edit] `null` for the kinds, «Add a tool». Ids only. */
@Parcelize
data class AgentToolsTarget(val agentId: AgentId, val roomId: RoomId, val edit: ToolEdit?) : NodeInputs, Parcelable

/** The form of the person's tool [toolId], of [kind]. */
@Parcelize
data class ToolEdit(val kind: RoomToolKind, val toolId: String) : Parcelable
