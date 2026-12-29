/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.RoomKindWait
import io.element.android.libraries.agentplatform.api.isOwnAssistant
import io.element.android.libraries.agentplatform.api.model.AgentCardResponse
import io.element.android.libraries.agentplatform.api.ownAssistantIds
import io.element.android.libraries.agentplatform.api.retryUntilTheRoomHasAKind
import io.element.android.libraries.agents.api.OwnAgents
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterOwnAgent
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import kotlin.time.DurationUnit

/**
 * The requests of Rust's Agent Center, sent through the account's platform client, their answers handed back as they came: what a status
 * or a body means is Rust's, and so is trying again. The client keeps what it does for every request: the token and its `401`, and a read
 * once more over a connection that was lost.
 */
class AgentCenterRequests(
    private val client: AgentPlatformClient,
    private val roomId: RoomId,
    /** The voice catalog, kept or read; null when there is none. */
    private val readCatalog: suspend () -> List<VoiceLanguage>?,
    /** The app's own edit that takes an agent's pause off; whether the server took it. */
    private val resume: suspend (agentId: String) -> Boolean,
    /** What a read of the list of my agents is kept in, for the next call's first frame. */
    private val ownAgents: OwnAgents,
    /** Every removal goes through it, and is sent again if the server never answers; every add too, which holds those back. */
    private val owedEnds: OwedEnds,
) {
    /** What came of [request]. [writeWait] waits out the platform's 503 on a control's write. */
    suspend fun answer(request: AgentCenterRequest, writeWait: RoomKindWait = RoomKindWait { delay(it) }): AgentCenterAnswer = when (request) {
        AgentCenterRequest.ListSessions -> client.voiceSessions.listForOwnerRaw(limit = SESSIONS_LIMIT).toHttp()
        // Rust waits out this one's 503 itself: no retry of the app's here
        is AgentCenterRequest.ReadControls -> client.sessionControls.getSessionControlsRaw(request.sessionId).toHttp()
        // The platform's own 503, waited out as an arm's of the room's tools; Rust sees the last answer
        is AgentCenterRequest.PutControl -> retryUntilTheRoomHasAKind(writeWait) {
            client.sessionControls.putSessionControlRaw(request.sessionId, request.control, request.body.toJsonBody())
        }.toHttp()
        is AgentCenterRequest.ReadProgress -> client.voiceSessions.fetchSessionRaw(request.sessionId).toHttp()
        is AgentCenterRequest.JoinCheck -> client.voiceSessions.joinCheckRaw(request.agentId, roomId.value).toHttp()
        // Rust's own second try too: it is another request
        is AgentCenterRequest.Attach -> owedEnds.add { client.voiceSessions.attachRaw(request.agentId, request.body.toJsonBody()).toHttp() }
        is AgentCenterRequest.End -> owedEnds.end(request.sessionId)
        is AgentCenterRequest.ReadUsage -> client.agentSpaces.fetchAgentUsageRaw(request.agentId).toHttp()
        AgentCenterRequest.ListOwnAgents -> AgentCenterAnswer.OwnAgents(readOwnAgents())
        AgentCenterRequest.ReadCatalog -> AgentCenterAnswer.Catalog(readCatalog())
        is AgentCenterRequest.Resume -> AgentCenterAnswer.Resumed(resume(request.agentId))
    }

    /** The personal space's assistants, in two reads; null when either fails, and none while there is no such space yet. */
    private suspend fun readOwnAgents(): List<AgentCenterOwnAgent>? {
        val agents = fetchMyAgents() ?: return null
        ownAgents.keep(agents.ownAssistantIds())
        return agents.filter { it.isOwnAssistant }.map {
            AgentCenterOwnAgent(
                id = it.agentId,
                userId = it.matrixUserId,
                displayName = it.displayName,
                avatarUrl = it.avatarMxc,
                lifecycleState = it.lifecycleState,
            )
        }
    }

    private suspend fun fetchMyAgents(): List<AgentCardResponse>? {
        val directory = client.agentSpaces.listMyAgentSpaces().getOrNull() ?: return null
        val personal = directory.spaces.firstOrNull { it.kind == PERSONAL_SPACE } ?: return emptyList()
        return client.agentSpaces.fetchMyAgentSpace(personal.orgId).getOrNull()?.agents
    }

    private companion object {
        const val SESSIONS_LIMIT = 50L
        const val PERSONAL_SPACE = "solo"
    }
}

/** The answer to a request that broke before it had one. */
internal fun AgentCenterRequest.failed(): AgentCenterAnswer = when (this) {
    AgentCenterRequest.ListOwnAgents -> AgentCenterAnswer.OwnAgents(agents = null)
    AgentCenterRequest.ReadCatalog -> AgentCenterAnswer.Catalog(languages = null)
    is AgentCenterRequest.Resume -> AgentCenterAnswer.Resumed(isOk = false)
    AgentCenterRequest.ListSessions,
    is AgentCenterRequest.ReadControls,
    is AgentCenterRequest.PutControl,
    is AgentCenterRequest.ReadProgress,
    is AgentCenterRequest.JoinCheck,
    is AgentCenterRequest.Attach,
    is AgentCenterRequest.End,
    is AgentCenterRequest.ReadUsage -> NO_ANSWER
}

private val NO_ANSWER = AgentCenterAnswer.Http(status = 0, body = "")

private val json = "application/json".toMediaType()

/** Bytes, so the content type stays as it is: with a text OkHttp adds a charset. */
private fun String.toJsonBody(): RequestBody = toByteArray().toRequestBody(json)

/** The status and the body as they came. Whatever left no answer is status 0: no network, a timeout, OkHttp's own «Canceled», no platform. */
private fun AgentPlatformResult<ResponseBody?>.toHttp(): AgentCenterAnswer.Http = when (this) {
    // In memory already, whole
    is AgentPlatformResult.Success -> AgentCenterAnswer.Http(status, value?.string().orEmpty())
    is AgentPlatformResult.Failure -> when (val error = error) {
        is AgentPlatformError.Http -> AgentCenterAnswer.Http(error.status, error.body, retryAfterS = error.retryAfter?.toInt(DurationUnit.SECONDS))
        is AgentPlatformError.Network,
        is AgentPlatformError.InvalidRequest,
        is AgentPlatformError.Decoding,
        is AgentPlatformError.NoPlatform -> NO_ANSWER
    }
}

/** With what the server said of when to try again. */
internal fun AgentPlatformResult<ResponseBody?>.toEndAnswer(): EndAnswer {
    val refused = errorOrNull() as? AgentPlatformError.Http
    return toHttp().let { EndAnswer(it.status, it.body, refused?.retryAfter?.inWholeSeconds?.toString()) }
}
