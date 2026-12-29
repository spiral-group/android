/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.impl.language.VoiceLanguageCatalog
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformServers
import io.element.android.libraries.agents.api.AgentEditor
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.OwnAgentsOfAccounts
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenters

/** Makes the [AgentCenter] of a call when it starts, off the main thread. The caller stops it when the call ends. */
fun interface AgentCenterFactory {
    fun create(matrixClient: MatrixClient, roomId: RoomId, call: AgentCenterCall): AgentCenter
}

@ContributesBinding(AppScope::class)
class DefaultAgentCenterFactory(
    private val centers: SpiralAgentCenters,
    private val platformClientFactory: AgentPlatformClientFactory,
    private val platformServers: AgentPlatformServers,
    private val agentEditor: AgentEditor,
    private val catalog: VoiceLanguageCatalog,
    private val dispatchers: CoroutineDispatchers,
    private val clock: CallClock,
    private val accountsOwedEnds: AccountsOwedEnds,
    private val ownAgents: OwnAgentsOfAccounts,
) : AgentCenterFactory {
    override fun create(matrixClient: MatrixClient, roomId: RoomId, call: AgentCenterCall): AgentCenter = DefaultAgentCenter(
        core = centers.create(roomId, isConfigured = platformServers.hasPlatform(matrixClient.sessionId)),
        requests = AgentCenterRequests(
            client = platformClientFactory.create(matrixClient),
            roomId = roomId,
            readCatalog = { catalog.load(matrixClient.sessionId).languages },
            resume = { agentEditor.edit(matrixClient, AgentId.of(it), AgentEdit(isPaused = false)) is AgentsResult.Success },
            ownAgents = ownAgents.of(matrixClient),
            owedEnds = accountsOwedEnds.of(matrixClient),
        ),
        owedEnds = accountsOwedEnds.of(matrixClient),
        room = MatrixAgentCenterRoom(matrixClient, roomId),
        call = call,
        sessionScope = matrixClient.sessionCoroutineScope,
        serial = dispatchers.computation.limitedParallelism(1),
        clock = clock,
    )
}
