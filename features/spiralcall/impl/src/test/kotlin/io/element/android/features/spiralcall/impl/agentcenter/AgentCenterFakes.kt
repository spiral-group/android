/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRoomRead
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import kotlinx.coroutines.flow.MutableSharedFlow

/** A call that keeps what the Agent Center told it. */
class FakeAgentCenterCall(
    private val refreshTranslationFactsLambda: suspend () -> Boolean = { true },
    private val onToggleJob: (AssistantJob) -> Unit = {},
) : AgentCenterCall {
    val ended = mutableListOf<Pair<AgentCenterAction, Boolean>>()

    /** The same ends, by what was asked. */
    val endedAsks = mutableListOf<Pair<AgentCenterAsk, Boolean>>()
    val moves = mutableListOf<Pair<String, String>>()
    val toggles = mutableListOf<AssistantJob>()

    override suspend fun refreshTranslationFacts(): Boolean = refreshTranslationFactsLambda()

    override fun moveTranslationToMyLanguage(sessionId: String, language: String) {
        moves += sessionId to language
    }

    override fun toggleJob(job: AssistantJob) {
        toggles += job
        onToggleJob(job)
    }

    var failedUndos = 0
        private set

    override fun onUndoFailed() {
        failedUndos++
    }

    override fun onEnded(asked: AgentCenterAsk, action: AgentCenterAction, isDone: Boolean) {
        endedAsks += asked to isDone
        ended += action to isDone
    }
}

class FakeAgentCenterRoom(
    private val readLambda: suspend () -> AgentCenterRoomRead? = { AgentCenterRoomRead(members = emptyList(), canKick = false) },
    private val inviteLambda: suspend (String) -> Boolean = { true },
    private val kickLambda: suspend (String) -> AgentCenterAnswer.Kick = { AgentCenterAnswer.Kick(isOk = true) },
) : AgentCenterRoom {
    override suspend fun read(): AgentCenterRoomRead? = readLambda()

    override suspend fun invite(agentUserId: String): Boolean = inviteLambda(agentUserId)

    override suspend fun kick(agentUserId: String): AgentCenterAnswer.Kick = kickLambda(agentUserId)
}

/** Removals that go to [client]'s server once, and what else was asked: «used …», «add». */
class FakeOwedEnds(private val client: AgentPlatformClient = FakeAgentPlatformClient()) : OwedEnds {
    val asked = mutableListOf<String>()
    override val answers = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override suspend fun end(sessionId: String): AgentCenterAnswer.Http {
        asked += "end $sessionId"
        return client.voiceSessions.endOrPurgeRaw(sessionId).toEndAnswer().let { AgentCenterAnswer.Http(it.status, it.body) }
    }

    override fun usedAgain(sessionId: String) {
        asked += "used $sessionId"
    }

    override suspend fun add(send: suspend () -> AgentCenterAnswer.Http): AgentCenterAnswer.Http {
        asked += "add"
        return send()
    }

    override suspend fun look() {
        asked += "look"
    }
}

/** The job of each account, by when Rust looks next. */
class FakeOwedEndsWork : OwedEndsWork {
    val set = mutableListOf<Pair<SessionId, Long?>>()

    override suspend fun set(sessionId: SessionId, atMs: Long?) {
        set += sessionId to atMs
    }

    override suspend fun <T : Any> running(sessionId: SessionId, block: suspend () -> T): T? = block()
}
