/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.OwnerDmInvite
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeAgentsRepository(
    private val editAgentResult: (AgentId, AgentEdit) -> AgentsResult<Unit> = { _, _ -> lambdaError() },
    private val joinRoomResult: (AgentId, RoomId) -> AgentsResult<Unit> = { _, _ -> lambdaError() },
    private val leaveRoomResult: (AgentId, RoomId) -> AgentsResult<Unit> = { _, _ -> lambdaError() },
    private val inviteOwnerToDmResult: suspend (AgentId) -> AgentsResult<OwnerDmInvite> = { lambdaError() },
    private val agentsBlockingResult: suspend (String) -> AgentsResult<Set<AgentId>> = { lambdaError() },
    private val unblockResult: (AgentId, String) -> AgentsResult<Unit> = { _, _ -> lambdaError() },
    private val markNotificationsSeenResult: () -> AgentsResult<Unit> = { lambdaError() },
    private val dismissVisitorMessageResult: (String) -> AgentsResult<Unit> = { lambdaError() },
) : AgentsRepository {
    override suspend fun editAgent(id: AgentId, edit: AgentEdit): AgentsResult<Unit> = simulateLongTask { editAgentResult(id, edit) }

    override suspend fun joinRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit> = simulateLongTask { joinRoomResult(id, roomId) }

    override suspend fun leaveRoom(id: AgentId, roomId: RoomId): AgentsResult<Unit> = simulateLongTask { leaveRoomResult(id, roomId) }

    override suspend fun inviteOwnerToDm(id: AgentId): AgentsResult<OwnerDmInvite> = simulateLongTask { inviteOwnerToDmResult(id) }

    override suspend fun agentsBlocking(contactId: String): AgentsResult<Set<AgentId>> = simulateLongTask { agentsBlockingResult(contactId) }

    override suspend fun unblock(id: AgentId, contactId: String): AgentsResult<Unit> = simulateLongTask { unblockResult(id, contactId) }

    override suspend fun markNotificationsSeen(): AgentsResult<Unit> = simulateLongTask { markNotificationsSeenResult() }

    override suspend fun dismissVisitorMessage(id: String): AgentsResult<Unit> = simulateLongTask { dismissVisitorMessageResult(id) }
}
