/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.chats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId

@ContributesNode(SessionScope::class)
@AssistedInject
class AgentChatListNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: AgentChatListPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId) : NodeInputs

    interface Callback : Plugin {
        fun openChat(roomId: RoomId)
    }

    private val callback: Callback = callback()
    private val presenter = presenterFactory.create(inputs<Inputs>().agentId)

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        // Gone: once, whatever recomposes
        LaunchedEffect(state.isGone) {
            if (state.isGone) navigateUp()
        }
        AgentChatListView(
            state = state,
            onChatClick = callback::openChat,
            onBackClick = ::navigateUp,
            modifier = modifier,
        )
    }
}
