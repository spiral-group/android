/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.impl.chattool.CallTranslationReaders
import io.element.android.features.spiralcall.impl.language.NeighbourLanguages
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenters
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import kotlinx.coroutines.CoroutineScope

/** The assistants of a call in a room, for the call's session to make. */
fun interface CallAssistantsFactory {
    /** [isWithAssistants]: nobody but assistants is in the chat; the interpreter is for the call with my own. */
    fun of(matrixClient: MatrixClient, roomId: RoomId, isWithAssistants: Boolean): (CallAssistantsHost, CoroutineScope) -> CallAssistants
}

@ContributesBinding(AppScope::class)
class DefaultCallAssistantsFactory(
    private val agentCenters: AgentCenterFactory,
    private val centers: SpiralAgentCenters,
    private val rules: SpiralCallAgents,
    private val picks: PickedAssistants,
    private val callTranslations: CallTranslationReaders,
    private val neighbours: NeighbourLanguages,
) : CallAssistantsFactory {
    override fun of(
        matrixClient: MatrixClient,
        roomId: RoomId,
        isWithAssistants: Boolean,
    ): (CallAssistantsHost, CoroutineScope) -> CallAssistants = { host, scope ->
        CallAssistants(
            createCenter = { call -> agentCenters.create(matrixClient, roomId, call) },
            rules = rules,
            startFailure = centers::startFailure,
            picks = picks.of(matrixClient.sessionId, roomId),
            listeningLanguage = { pickedAgentId ->
                callTranslations.of(matrixClient, roomId).read(pickedAgentId?.let(AgentId::of))
                    ?.let { read -> Result.success(read.tool.language.takeIf { read.tool.isEnabled }) }
                    ?: Result.failure(IllegalStateException("The chat's call translation wasn't read"))
            },
            host = host,
            scope = scope,
            neighbour = if (isWithAssistants) neighbours.of(matrixClient.sessionId) else null,
        )
    }
}
