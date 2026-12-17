/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.blocked

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.toSnackbarMessage
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@AssistedInject
class AgentBlockedPresenter(
    @Assisted private val agentId: AgentId,
    private val store: AgentsStore,
    private val repository: AgentsRepository,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<AgentBlockedState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId): AgentBlockedPresenter
    }

    @Composable
    override fun present(): AgentBlockedState {
        val coroutineScope = rememberCoroutineScope()
        val blocksResource = remember { AgentsResource.Blocks(agentId) }
        val blocks by store.collectShown(blocksResource)
        val agent by remember { store.read(AgentsResource.Agent(agentId)) }.collectAsState()
        val spaces by remember { store.read(AgentsResource.Spaces) }.collectAsState()
        val line by store.syncLine.collectAsState()
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()

        val agentName = agent.valueOrNull()?.detail?.displayName ?: spaces.valueOrNull()?.card(agentId)?.displayName.orEmpty()
        var unblocking by remember { mutableStateOf<String?>(null) }
        var confirming by remember { mutableStateOf<BlockedContact?>(null) }
        var more by remember { mutableStateOf<LoadMore?>(null) }

        // One at a time; it ends even when the screen is left, so the list held is the server's
        fun unblock(contact: BlockedContact) = coroutineScope.launch {
            unblocking = contact.contactId
            withContext(NonCancellable) {
                when (val result = repository.unblock(agentId, contact.contactId)) {
                    // The store has taken the row out
                    is AgentsResult.Success -> snackbarDispatcher.post(
                        SpiralSnackbarText.Text(SpiralStrings.screen_room_member_details_agent_unblock_done, listOf(agentName)).toSnackbarMessage()
                    )
                    is AgentsResult.Failure -> {
                        Timber.w("Couldn't unblock a contact of an agent: %s", result.error::class.simpleName)
                        snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_room_member_details_agent_unblock_failed))
                    }
                }
            }
            unblocking = null
        }

        fun loadMore() = coroutineScope.launch {
            if (more == LoadMore.Loading) return@launch
            more = LoadMore.Loading
            more = when (store.loadMore(blocksResource)) {
                is AgentsResult.Success -> null
                is AgentsResult.Failure -> LoadMore.Failed
            }
        }

        fun handleEvent(event: AgentBlockedEvent) {
            when (event) {
                is AgentBlockedEvent.Unblock -> if (unblocking == null) confirming = event.contact
                AgentBlockedEvent.Confirm -> {
                    val contact = confirming
                    confirming = null
                    if (contact != null && unblocking == null) unblock(contact)
                }
                AgentBlockedEvent.Cancel -> confirming = null
                AgentBlockedEvent.LoadMore -> loadMore()
                AgentBlockedEvent.Retry -> coroutineScope.launch { store.reread(blocksResource) }
            }
        }

        return AgentBlockedState(
            agentName = agentName,
            list = blocks.toListState(more),
            unblocking = unblocking,
            confirming = confirming,
            line = line,
            snackbarMessage = snackbarMessage,
            eventSink = ::handleEvent,
        )
    }
}

private fun AgentsRead<Paged<BlockedContact>>.toListState(more: LoadMore?): BlockedListState = when (this) {
    AgentsRead.Loading -> BlockedListState.Loading
    is AgentsRead.Failed -> BlockedListState.Failed
    is AgentsRead.Loaded -> when {
        value.items.isEmpty() -> BlockedListState.Empty
        else -> BlockedListState.Rows(
            items = value.items,
            more = when {
                value.nextCursor == null -> LoadMore.None
                else -> more ?: LoadMore.Ready
            },
        )
    }
}
