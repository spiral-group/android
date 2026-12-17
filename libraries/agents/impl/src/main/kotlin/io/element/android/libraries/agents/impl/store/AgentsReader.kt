/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.store

import dev.zacsweers.metro.Inject
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.RoomKindWait
import io.element.android.libraries.agentplatform.api.isRoomKindUnread
import io.element.android.libraries.agentplatform.api.retryUntilTheRoomHasAKind
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.AgentSpace
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.impl.mapping.toAgentsError
import io.element.android.libraries.agents.impl.mapping.toBlockedContact
import io.element.android.libraries.agents.impl.mapping.toCard
import io.element.android.libraries.agents.impl.mapping.toDetail
import io.element.android.libraries.agents.impl.mapping.toEditSchema
import io.element.android.libraries.agents.impl.mapping.toNeedsAction
import io.element.android.libraries.agents.impl.mapping.toRoom
import io.element.android.libraries.agents.impl.mapping.toRow
import io.element.android.libraries.agents.impl.mapping.toUsage
import io.element.android.libraries.agents.impl.mapping.toVerification
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody

/** How a read of a resource ended. */
sealed interface AgentsAnswer {
    /**
     * @property isPartial part of it failed, so it is shown and read again.
     * @property needsAction the answer holds what waits too.
     * @property value what to hold, made of what is held when the answer is written.
     */
    data class Read(
        val isPartial: Boolean = false,
        val needsAction: NeedsAction? = null,
        val value: (held: Any?) -> Any,
    ) : AgentsAnswer

    /**
     * @property error why it failed.
     * @property isAfterRetries the app tried it again already (a tools catalog's 503), so the core adds no retry of its own.
     */
    data class Failed(val error: AgentsError, val isAfterRetries: Boolean = false) : AgentsAnswer
}

/** The requests behind a resource, put together (W4 § 6.5). */
@Inject
class AgentsReader(
    private val client: AgentPlatformClient,
    private val rules: RoomToolsRules,
    private val dispatchers: CoroutineDispatchers,
) {
    /** [joinWait] waits out a tools catalog's 503; without one, the 503's own delays. */
    suspend fun read(resource: AgentsResourceKey, limit: Int?, joinWait: RoomKindWait? = null): AgentsAnswer = when (resource) {
        AgentsResourceKey.Spaces -> readSpaces()
        is AgentsResourceKey.Agent -> readAgent(resource.agentId)
        is AgentsResourceKey.Usage -> client.agentSpaces.fetchAgentUsage(resource.agentId).toAnswer { it.toUsage() }
        is AgentsResourceKey.EditSchema -> client.agentSpaces.fetchAgentEditSchema(resource.agentId).toAnswer { it.toEditSchema() }
        // The whole of what waits, and the visitors' entries, come with any page.
        AgentsResourceKey.NeedsAction -> client.notifications.getNotifications(limit?.toLong(), null).toAnswer { it.toNeedsAction() }
        is AgentsResourceKey.Activity,
        is AgentsResourceKey.Blocks,
        AgentsResourceKey.HubActivity -> readPage(resource, cursor = null, limit)
        // The SDK's rules read both bodies (spiral-platform::tools); one they can't read is a failed read, never "no tools"
        is AgentsResourceKey.RoomTools -> client.tools.getRoomTools(resource.roomId).toBodyAnswer(rules::parseRoomTools)
        is AgentsResourceKey.ToolsCatalog -> readCatalog(resource, joinWait)
        // Not read yet: it comes with the consent (A12-3).
        AgentsResourceKey.AiConsent -> error("No reader for $resource")
    }

    /**
     * While the agent hasn't joined the room, which it does a moment after the invite, the catalog is the platform's 503: up to three more
     * tries, waited through [joinWait]. A 503 still there after them is failed after retries: the screen's Try again is the next.
     */
    private suspend fun readCatalog(resource: AgentsResourceKey.ToolsCatalog, joinWait: RoomKindWait?): AgentsAnswer {
        val call = suspend { client.tools.getToolsCatalog(resource.agentId, resource.roomId) }
        val result = if (joinWait == null) retryUntilTheRoomHasAKind(call = call) else retryUntilTheRoomHasAKind(joinWait, call)
        val answer = result.toBodyAnswer(rules::parseCatalog)
        return if (answer is AgentsAnswer.Failed && result.errorOrNull()?.isRoomKindUnread == true) answer.copy(isAfterRetries = true) else answer
    }

    /** A page of a list, from its start without a [cursor]. Its value is a [Paged]. */
    suspend fun readPage(resource: AgentsResourceKey, cursor: String?, limit: Int?): AgentsAnswer = when (resource) {
        is AgentsResourceKey.Activity -> {
            val filter = ActivityFilter.valueOf(resource.filter).wire
            client.agents.listAgentActivity(resource.agentId, filter, limit?.toLong(), cursor)
                .toAnswer { page -> Paged(page.items.map { it.toRow() }.toImmutableList(), page.nextCursor) }
        }
        is AgentsResourceKey.Blocks -> client.agents.listAgentBlocks(resource.agentId, limit?.toLong(), cursor)
            .toAnswer { page -> Paged(page.blocks.map { it.toBlockedContact() }.toImmutableList(), page.nextCursor) }
        AgentsResourceKey.HubActivity -> when (val result = client.notifications.getNotifications(limit?.toLong(), cursor)) {
            is AgentPlatformResult.Success -> {
                val page = Paged(result.value.activity.map { it.toRow() }.toImmutableList(), result.value.nextActivityCursor)
                AgentsAnswer.Read(needsAction = result.value.toNeedsAction()) { page }
            }
            is AgentPlatformResult.Failure -> AgentsAnswer.Failed(result.error.toAgentsError())
        }
        else -> error("$resource is not paged")
    }

    /** Each space's agents, in the directory's order. Companies are not ported: neither read nor listed. */
    private suspend fun readSpaces(): AgentsAnswer {
        val directory = when (val result = client.agentSpaces.listMyAgentSpaces()) {
            is AgentPlatformResult.Success -> result.value
            is AgentPlatformResult.Failure -> return AgentsAnswer.Failed(result.error.toAgentsError())
        }
        val summaries = directory.spaces.filter { it.kind != COMPANY_KIND }
        val agents = summaries.associate { summary ->
            // A space the directory says is empty isn't waited for, nor can its read fail (W6 § 4.2)
            if (summary.agentCount == 0L) return@associate summary.orgId to persistentListOf()
            val detail = client.agentSpaces.fetchMyAgentSpace(summary.orgId).getOrNull()
            summary.orgId to detail?.agents?.mapNotNull { it.toCard() }?.toImmutableList()
        }
        val failed = agents.filterValues { it == null }.keys
        return AgentsAnswer.Read(isPartial = failed.isNotEmpty()) { held ->
            val heldSpaces = (held as? AgentSpaces)?.spaces.orEmpty().associateBy { it.id }
            AgentSpaces(
                spaces = summaries.map { summary ->
                    AgentSpace(
                        id = summary.orgId,
                        isPersonal = summary.kind == PERSONAL_KIND,
                        name = summary.name,
                        // What was read of one that failed now stays.
                        agents = agents[summary.orgId] ?: heldSpaces[summary.orgId]?.agents,
                    )
                }.toImmutableList(),
                isProvisioning = directory.provisioningStatus == PROVISIONING,
                failedSpaceIds = failed.toImmutableSet(),
            )
        }
    }

    /** The read model and the rooms are both required; verifications that can't be read keep the last. */
    private suspend fun readAgent(agentId: String): AgentsAnswer {
        val detail = when (val result = client.agentSpaces.fetchAgentReadModel(agentId)) {
            is AgentPlatformResult.Success -> result.value.toDetail() ?: return AgentsAnswer.Failed(AgentsError.Transport)
            is AgentPlatformResult.Failure -> return AgentsAnswer.Failed(result.error.toAgentsError())
        }
        val rooms = when (val result = client.agentSpaces.fetchAgentRoomView(agentId)) {
            is AgentPlatformResult.Success -> result.value.rooms.mapNotNull { it.toRoom(rules) }.toImmutableList()
            is AgentPlatformResult.Failure -> return AgentsAnswer.Failed(result.error.toAgentsError())
        }
        val waiting = client.verifications.listForAgent(agentId).getOrNull()?.items?.map { it.toVerification() }
        val verifications = waiting?.filterNot { it.state.isTerminal }?.toImmutableList()
        return AgentsAnswer.Read { held ->
            AgentPage(detail, rooms, verifications ?: (held as? AgentPage)?.verifications)
        }
    }

    private fun <T> AgentPlatformResult<T>.toAnswer(transform: (T) -> Any): AgentsAnswer = when (this) {
        is AgentPlatformResult.Success -> {
            val read = transform(value)
            AgentsAnswer.Read { read }
        }
        is AgentPlatformResult.Failure -> AgentsAnswer.Failed(error.toAgentsError())
    }

    private suspend fun AgentPlatformResult<ResponseBody>.toBodyAnswer(parse: (String) -> Any?): AgentsAnswer = when (this) {
        is AgentPlatformResult.Success -> {
            val body = value
            // Closed however the read ends, a cancellation included
            val text = try {
                withContext(dispatchers.io) { runCatchingExceptions { body.string() }.getOrNull() }
            } finally {
                body.close()
            }
            val read = text?.let(parse)
            if (read == null) AgentsAnswer.Failed(AgentsError.Transport) else AgentsAnswer.Read { read }
        }
        is AgentPlatformResult.Failure -> AgentsAnswer.Failed(error.toAgentsError())
    }

    private companion object {
        const val COMPANY_KIND = "company"
        const val PERSONAL_KIND = "solo"
        const val PROVISIONING = "in_progress"
    }
}
