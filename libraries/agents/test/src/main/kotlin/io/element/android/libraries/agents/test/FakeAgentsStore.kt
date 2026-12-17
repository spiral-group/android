/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.tests.testutils.simulateLongTask
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

/** Records what is shown and asked for; what is read is given. */
class FakeAgentsStore(
    private val rereadResult: suspend (AgentsResource<*>) -> Unit = {},
    private val agentJoinWaitResult: suspend (AgentsResource.ToolsCatalog, Duration) -> Unit = { _, duration -> delay(duration) },
    private val loadMoreResult: (AgentsResource<*>) -> AgentsResult<Unit> = { AgentsResult.Success(Unit) },
) : AgentsStore {
    override val syncLine = MutableStateFlow<SyncLine?>(null)
    override val needsActionCount = MutableStateFlow<Int?>(null)

    private val reads = mutableMapOf<AgentsResourceKey, MutableStateFlow<AgentsRead<Any>>>()
    private val ownerships = mutableMapOf<UserId, MutableStateFlow<AgentOwnership>>()
    private val _shown = mutableListOf<AgentsResource<*>>()
    private val _refreshed = mutableListOf<AgentsResource<*>>()
    private val _reread = mutableListOf<AgentsResource<*>>()
    private val _editedAgents = mutableListOf<AgentDetail>()
    private val _ownerDmInvites = mutableListOf<Pair<AgentId, RoomId?>>()
    private val _removedBlocks = mutableListOf<Pair<AgentId, String>>()
    private val _removedVisitorMessages = mutableListOf<String>()
    private val _restoredVisitorMessages = mutableListOf<VisitorMessage>()
    private val waitingForTheAgent = mutableMapOf<AgentsResourceKey, MutableStateFlow<Boolean>>()
    private val _roomAgents = mutableListOf<Pair<RoomId, Set<UserId>?>>()

    /** Once for each that shows it now. */
    val shown: List<AgentsResource<*>> get() = _shown
    val refreshed: List<AgentsResource<*>> get() = _refreshed
    val reread: List<AgentsResource<*>> get() = _reread
    val editedAgents: List<AgentDetail> get() = _editedAgents
    val ownerDmInvites: List<Pair<AgentId, RoomId?>> get() = _ownerDmInvites
    val removedBlocks: List<Pair<AgentId, String>> get() = _removedBlocks
    val removedVisitorMessages: List<String> get() = _removedVisitorMessages
    val restoredVisitorMessages: List<VisitorMessage> get() = _restoredVisitorMessages

    /** What the room said of its joined agents, in order; `null` for an unwatch. */
    val roomAgents: List<Pair<RoomId, Set<UserId>?>> get() = _roomAgents

    fun givenWaitingForTheAgent(resource: AgentsResource.ToolsCatalog, isWaiting: Boolean) {
        waitingFlow(resource.key).value = isWaiting
    }

    fun <T : Any> givenRead(resource: AgentsResource<T>, read: AgentsRead<T>) {
        flow(resource.key).value = read
    }

    fun <T : Any> givenLoaded(resource: AgentsResource<T>, value: T, isStale: Boolean = false) =
        givenRead(resource, AgentsRead.Loaded(value, isStale))

    fun givenOwnership(userId: UserId, ownership: AgentOwnership) {
        ownershipFlow(userId).value = ownership
    }

    override fun <T : Any> read(resource: AgentsResource<T>): StateFlow<AgentsRead<T>> {
        @Suppress("UNCHECKED_CAST")
        return flow(resource.key) as StateFlow<AgentsRead<T>>
    }

    override fun show(resource: AgentsResource<*>): AutoCloseable {
        _shown += resource
        var isClosed = false
        return AutoCloseable {
            if (!isClosed) {
                isClosed = true
                _shown -= resource
            }
        }
    }

    override fun refresh(resource: AgentsResource<*>) {
        _refreshed += resource
    }

    override suspend fun reread(resource: AgentsResource<*>) = simulateLongTask {
        _reread += resource
        rereadResult(resource)
    }

    override suspend fun loadMore(resource: AgentsResource<*>): AgentsResult<Unit> = simulateLongTask { loadMoreResult(resource) }

    override fun ownership(userId: UserId): Flow<AgentOwnership> = ownershipFlow(userId)

    override fun heldDetail(userId: UserId): AgentDetail? = reads.values.firstNotNullOfOrNull { read ->
        ((read.value as? AgentsRead.Loaded)?.value as? AgentPage)?.detail?.takeIf { it.userId == userId }
    }

    override fun agentEdited(answer: AgentDetail) {
        _editedAgents += answer
    }

    override fun ownerDmInvited(agentId: AgentId, roomId: RoomId?) {
        _ownerDmInvites += agentId to roomId
    }

    override fun blockRemoved(agentId: AgentId, contactId: String) {
        _removedBlocks += agentId to contactId
    }

    override fun isWaitingForTheAgent(resource: AgentsResource.ToolsCatalog): StateFlow<Boolean> = waitingFlow(resource.key)

    override fun roomAgentsChanged(roomId: RoomId, joined: Set<UserId>) {
        _roomAgents += roomId to joined
    }

    override fun roomAgentsUnwatched(roomId: RoomId) {
        _roomAgents += roomId to null
    }

    override suspend fun <T> withAgentJoinWait(resource: AgentsResource.ToolsCatalog, block: suspend (wait: suspend (Duration) -> Unit) -> T): T =
        block { agentJoinWaitResult(resource, it) }

    override fun visitorMessageRemoved(id: String) {
        _removedVisitorMessages += id
    }

    override fun visitorMessageRestored(message: VisitorMessage) {
        _restoredVisitorMessages += message
    }

    private fun flow(key: AgentsResourceKey) = reads.getOrPut(key) { MutableStateFlow(AgentsRead.Loading) }

    private fun waitingFlow(key: AgentsResourceKey) = waitingForTheAgent.getOrPut(key) { MutableStateFlow(false) }

    private fun ownershipFlow(userId: UserId) = ownerships.getOrPut(userId) { MutableStateFlow(AgentOwnership.Unknown(isReading = true)) }
}
