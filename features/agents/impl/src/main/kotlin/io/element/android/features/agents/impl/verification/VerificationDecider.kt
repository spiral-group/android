/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.VerificationRepository
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/** What the owner said of the comparison. */
enum class VerificationChoice { Confirm, Reject }

/**
 * The owner's decisions of verifications, for the session rather than one page: the only caller of [VerificationRepository]'s
 * confirm and reject. One of a verification at a time, sent once and never again by itself; the page can be left while it is on its
 * way, and a page opened meanwhile sees it there ([sending]) and takes no tap.
 */
@SingleIn(SessionScope::class)
@Inject
class VerificationDecider(
    private val repository: VerificationRepository,
    private val store: AgentsStore,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    private val sendingState = MutableStateFlow<ImmutableMap<VerificationId, VerificationChoice>>(persistentMapOf())

    /** The decisions on their way. */
    val sending: StateFlow<ImmutableMap<VerificationId, VerificationChoice>> = sendingState.asStateFlow()

    /**
     * Sends [choice] once and returns the server's answer, unless a decision of [id] is on its way already: then nothing is sent and
     * this returns `null`. The request outlives whoever asked for it.
     */
    fun decide(id: VerificationId, agentId: AgentId, choice: VerificationChoice): Deferred<AgentsResult<AgentVerification>>? {
        var isStarted = false
        sendingState.update { sending ->
            if (id in sending) {
                sending
            } else {
                isStarted = true
                (sending + (id to choice)).toImmutableMap()
            }
        }
        if (!isStarted) return null
        return sessionCoroutineScope.async {
            try {
                val result = when (choice) {
                    VerificationChoice.Confirm -> repository.confirm(id)
                    VerificationChoice.Reject -> repository.reject(id)
                }
                Timber.i(
                    "Verification %s of agent %s, %s: %s",
                    id.value,
                    agentId.value,
                    choice.name,
                    (result as? AgentsResult.Failure)?.error?.let { it::class.simpleName } ?: "taken",
                )
                // Whatever the answer said, it may have changed what waits: a refusal can come after the server took it
                rereadAfterDecision(agentId)
                result
            } finally {
                sendingState.update { (it - id).toImmutableMap() }
            }
        }
    }

    /** What waits and the agent's page may have changed: read again now, as iOS waits for the stream to say so. */
    private fun rereadAfterDecision(agentId: AgentId) {
        val agent = AgentsResource.Agent(agentId)
        listOfNotNull(AgentsResource.NeedsAction, agent.takeIf { store.read(it).value !is AgentsRead.Loading })
            .forEach { sessionCoroutineScope.launch { store.reread(it) } }
    }
}
