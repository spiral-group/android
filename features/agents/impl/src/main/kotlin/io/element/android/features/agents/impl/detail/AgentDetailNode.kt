/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.appyx.launchMolecule
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

@ContributesNode(SessionScope::class)
@AssistedInject
class AgentDetailNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: AgentDetailPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId) : NodeInputs

    interface Callback : Plugin {
        fun open(target: AgentPageTarget)

        fun openRoom(roomId: RoomId)

        fun openAddToChatPicker(filter: RoomSelectFilter.AddAgent)
    }

    private val callback: Callback = callback()

    // A pick is taken once, whenever the presenter collects it
    private val pickedRooms = Channel<RoomId>(Channel.CONFLATED)
    private val navigator = object : AgentDetailNavigator {
        override fun openRoom(roomId: RoomId) = callback.openRoom(roomId)

        override fun openAddToChatPicker(filter: RoomSelectFilter.AddAgent) = callback.openAddToChatPicker(filter)
    }
    private val presenter = presenterFactory.create(inputs<Inputs>().agentId, navigator, pickedRooms.receiveAsFlow())

    // As long as the node: a write or an add outlives a screen pushed over the page, which stops showing what it reads
    private val stateFlow = launchMolecule { presenter.present() }

    /** The person picked the chat to add the agent to. */
    fun onRoomPicked(roomId: RoomId) {
        pickedRooms.trySend(roomId)
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state by stateFlow.collectAsState()
        // Gone: once, whatever recomposes
        LaunchedEffect(state.isGone) {
            if (state.isGone) navigateUp()
        }
        AgentDetailView(
            state = state,
            onOpen = callback::open,
            onBackClick = ::navigateUp,
            modifier = modifier,
        )
    }
}
