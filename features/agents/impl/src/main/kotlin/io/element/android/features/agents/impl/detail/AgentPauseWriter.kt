/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * An agent's pause as it is written (W5 § 4), for the whole session rather than one page: a page left and opened again meanwhile
 * shows the value on its way and takes no tap, so two writes of one agent never race and the last to land is the person's last.
 */
@SingleIn(SessionScope::class)
@Inject
class AgentPauseWriter(
    private val repository: AgentsRepository,
    private val store: AgentsStore,
    private val snackbarDispatcher: SnackbarDispatcher,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    private val pendingState = MutableStateFlow<Map<AgentId, Boolean>>(emptyMap())

    /** The value being written, per agent. */
    val pending: StateFlow<Map<AgentId, Boolean>> = pendingState.asStateFlow()

    /** Writes [isPaused] unless a write of this agent is out already; then the agent and its blocks are read again. */
    fun write(agentId: AgentId, isPaused: Boolean) {
        var isStarted = false
        pendingState.update { pending ->
            if (agentId in pending) {
                pending
            } else {
                isStarted = true
                pending + (agentId to isPaused)
            }
        }
        if (!isStarted) return
        sessionCoroutineScope.launch {
            try {
                writePause(agentId, isPaused)
                coroutineScope {
                    launch { store.reread(AgentsResource.Agent(agentId)) }
                    launch { store.reread(AgentsResource.Blocks(agentId)) }
                }
            } finally {
                pendingState.update { it - agentId }
            }
        }
    }

    /** A pause that failed after it was stored is sent once more; a resume is not. */
    private suspend fun writePause(agentId: AgentId, isPaused: Boolean) {
        val edit = AgentEdit(isPaused = isPaused)
        var result = repository.editAgent(agentId, edit)
        if (isPaused && result.isServerError()) result = repository.editAgent(agentId, edit)
        if (result is AgentsResult.Failure) {
            snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_agent_edit_failure))
        }
    }
}

private fun AgentsResult<Unit>.isServerError() = (this as? AgentsResult.Failure)?.error == AgentsError.Server(500)
