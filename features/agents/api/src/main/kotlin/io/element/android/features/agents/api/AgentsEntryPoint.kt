/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.api

import android.os.Parcelable
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.parcelize.Parcelize

/** The screens of the Agents tab, pushed over Home. Its root is the tab itself. */
interface AgentsEntryPoint : FeatureEntryPoint {
    fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: AgentsInitialTarget,
        callback: Callback,
    ): Node

    interface Callback : Plugin {
        /** A chat, over these screens: Back comes back to them. */
        fun openRoom(roomId: RoomId)
    }
}

/** Where the Agents screens open. The lanes that bring the hub's cards, verifications and the other ways in add theirs. */
sealed interface AgentsInitialTarget : NodeInputs, Parcelable {
    /** The bell: what waits for the person. */
    @Parcelize
    data object Hub : AgentsInitialTarget

    /** One of the person's agents. Its card, as the tab showed it, comes from the store. */
    @Parcelize
    data class Agent(val agentId: AgentId) : AgentsInitialTarget

    /**
     * A card the owner decides. [viaHub]: the hub is under it, so Back lands there (a notification's way in, W5 § 7); otherwise Back
     * leaves the Agents screens.
     */
    @Parcelize
    data class Approval(val id: ApprovalId, val viaHub: Boolean) : AgentsInitialTarget

    /** One agent's activity, all of it: the owner's agent's row in a chat's details (W5 § 7). */
    @Parcelize
    data class Activity(val agentId: AgentId) : AgentsInitialTarget

    /** Someone asks to verify an agent's device: the page alone, Back leaves the Agents screens (W5 § 7). */
    @Parcelize
    data class Verification(val id: VerificationId) : AgentsInitialTarget

    /** One agent's chats on a screen of their own: a profile's way in. */
    @Parcelize
    data class Chats(val agentId: AgentId) : AgentsInitialTarget

    /** One agent's AI limit: its chat's details' way in. */
    @Parcelize
    data class Usage(val agentId: AgentId) : AgentsInitialTarget
}
