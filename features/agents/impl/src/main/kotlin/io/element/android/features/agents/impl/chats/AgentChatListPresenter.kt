/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.chats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.detail.agentChatsState
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.launch

@AssistedInject
class AgentChatListPresenter(
    @Assisted private val agentId: AgentId,
    private val store: AgentsStore,
    private val matrixClient: MatrixClient,
) : Presenter<AgentChatListState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId): AgentChatListPresenter
    }

    @Composable
    override fun present(): AgentChatListState {
        val coroutineScope = rememberCoroutineScope()
        val agentResource = remember { AgentsResource.Agent(agentId) }
        val agent by store.collectShown(agentResource)
        val spaces by remember { store.read(AgentsResource.Spaces) }.collectAsState()
        val line by store.syncLine.collectAsState()

        val card = spaces.valueOrNull()?.card(agentId)
        val isGone = (agent as? AgentsRead.Failed)?.error == AgentsError.NotFound
        LaunchedEffect(isGone) {
            // The tab must not list it any more
            if (isGone) store.refresh(AgentsResource.Spaces)
        }
        // As many as the card counts (W5 § 4.4)
        val chats = agentChatsState(
            matrixClient = matrixClient,
            agent = agent,
            card = card,
            agentUserId = agent.valueOrNull()?.detail?.userId ?: card?.userId,
            placeholderRows = { it ?: 0 },
        )

        fun handleEvent(event: AgentChatListEvent) {
            when (event) {
                AgentChatListEvent.Retry -> coroutineScope.launch { store.reread(agentResource) }
            }
        }

        return AgentChatListState(
            chats = chats,
            isGone = isGone,
            line = line,
            eventSink = ::handleEvent,
        )
    }
}
