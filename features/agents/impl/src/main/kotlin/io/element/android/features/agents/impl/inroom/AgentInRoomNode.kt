/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.inroom

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId

@ContributesNode(SessionScope::class)
@AssistedInject
class AgentInRoomNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: AgentInRoomPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId, val roomId: RoomId) : NodeInputs

    /** Opens the chat, or the agent's tools there: the flow's. */
    interface Callback : Plugin {
        fun openChat(roomId: RoomId)

        fun openTools(target: AgentToolsTarget)
    }

    private val callback: Callback = callback()
    private val presenter = inputs<Inputs>().let { inputs ->
        presenterFactory.create(
            inputs.agentId,
            inputs.roomId,
            object : AgentInRoomNavigator {
                override fun openChat(roomId: RoomId) = callback.openChat(roomId)

                override fun openTools(target: AgentToolsTarget) = callback.openTools(target)

                override fun close() = navigateUp()
            },
        )
    }

    @Composable
    override fun View(modifier: Modifier) {
        AgentInRoomView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}
