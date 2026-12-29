/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.data

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.roomtools.api.RoomToolsWriter
import io.element.android.features.roomtools.api.ToolAnswer
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.RoomKindWait
import io.element.android.libraries.agentplatform.api.model.ArmToolRequest
import io.element.android.libraries.agentplatform.api.retryUntilTheRoomHasAKind
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.api.tools.kind
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.serialization.json.Json

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultRoomToolsWriter(
    private val client: AgentPlatformClient,
    private val repository: AgentsRepository,
    private val store: AgentsStore,
    private val rules: RoomToolsRules,
) : RoomToolsWriter {
    override suspend fun arm(agentId: AgentId, roomId: RoomId, params: ToolParams, trigger: ToolTrigger, replacesToolId: String?): ToolWriteResult {
        // A kind newer than this build is only ever turned off here
        val kind = params.kind ?: return ToolWriteResult.Refused(ToolWriteError.Unknown)
        val request = json.decodeFromString(ArmToolRequest.serializer(), rules.armBody(params, trigger, replacesToolId))
        // The platform's 503 armed nothing: the agent hasn't joined the room yet, which it does a moment after the invite. Up to three
        // more tries after Retry-After, a wait the room's word of the join cuts short (iOS's arm), then the form says it failed and keeps
        // what was typed
        val result = store.withAgentJoinWait(AgentsResource.ToolsCatalog(agentId, roomId)) { wait ->
            retryUntilTheRoomHasAKind(RoomKindWait { wait(it) }) { client.tools.postTool(agentId.value, roomId.value, request) }
        }
        return when (result) {
            is AgentPlatformResult.Success -> done(roomId)
            is AgentPlatformResult.Failure -> ToolWriteResult.Refused(rules.writeError(result.error, kind))
        }
    }

    override suspend fun turnOff(agentId: AgentId, roomId: RoomId, toolId: String): ToolWriteResult =
        when (val result = client.tools.deleteTool(agentId.value, roomId.value, toolId)) {
            is AgentPlatformResult.Success -> done(roomId)
            // A turn off has the general words only (W6 § 5.3): its problem types are an arm's
            is AgentPlatformResult.Failure -> ToolWriteResult.Refused(rules.writeError(result.error, kind = null))
        }

    override suspend fun turnOffAnswer(agentId: AgentId, roomId: RoomId, toolId: String): ToolAnswer =
        when (val result = client.tools.deleteToolRaw(agentId.value, roomId.value, toolId)) {
            is AgentPlatformResult.Success -> {
                store.reread(AgentsResource.RoomTools(roomId))
                // In memory already, whole
                ToolAnswer(result.status, result.value?.string().orEmpty())
            }
            is AgentPlatformResult.Failure -> (result.error as? AgentPlatformError.Http)?.let { ToolAnswer(it.status, it.body) } ?: NO_ANSWER
        }

    override suspend fun removeAgent(agentId: AgentId, roomId: RoomId): Boolean = when (repository.leaveRoom(agentId, roomId)) {
        is AgentsResult.Success -> {
            store.reread(AgentsResource.RoomTools(roomId))
            true
        }
        is AgentsResult.Failure -> false
    }

    private suspend fun done(roomId: RoomId): ToolWriteResult {
        store.reread(AgentsResource.RoomTools(roomId))
        return ToolWriteResult.Done
    }
}

/** No answer, or one the app can't read, is status 0: "Something went wrong", and the form keeps what was typed. */
internal fun RoomToolsRules.writeError(error: AgentPlatformError, kind: RoomToolKind?): ToolWriteError = when (error) {
    is AgentPlatformError.Http -> writeError(error.status, error.problem?.type, kind)
    else -> writeError(status = 0, problemType = null, kind = kind)
}

private val NO_ANSWER = ToolAnswer(status = 0, body = "")

private val json = Json { ignoreUnknownKeys = true }
