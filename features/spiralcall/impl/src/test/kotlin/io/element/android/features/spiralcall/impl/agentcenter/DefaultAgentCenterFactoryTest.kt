/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.language.CatalogLoad
import io.element.android.features.spiralcall.impl.language.VoiceLanguageCatalog
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterEffect
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.agentcenter.FakeSpiralAgentCenter
import io.element.android.libraries.matrix.test.spiral.agentcenter.FakeSpiralAgentCenters
import io.element.android.libraries.matrix.test.spiral.agentcenter.aStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAgentCenterFactoryTest {
    @Test
    fun `a call's Agent Center is made of its room, its account and the session's scope`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CoroutineScope(SupervisorJob() + dispatcher)
        val matrixClient = FakeMatrixClient(sessionCoroutineScope = session)
        val languages = listOf(VoiceLanguage("uk", "Ukrainian"))
        val edits = mutableListOf<Pair<String, AgentEdit>>()
        var isTaken = true
        val core = FakeSpiralAgentCenter {
            if (it.name == "reload") {
                aStep(
                    AgentCenterEffect.Request(1, AgentCenterRequest.ReadCatalog),
                    AgentCenterEffect.Request(2, AgentCenterRequest.Resume("a")),
                )
            } else {
                aStep()
            }
        }
        val factory = DefaultAgentCenterFactory(
            centers = FakeSpiralAgentCenters(center = { room, isConfigured ->
                assertThat(room to isConfigured).isEqualTo(A_ROOM_ID to true)
                core
            }),
            platformClientFactory = { FakeAgentPlatformClient() },
            platformServers = { it == A_SESSION_ID },
            agentEditor = { client, id, edit ->
                assertThat(client).isSameInstanceAs(matrixClient)
                edits += id.value to edit
                if (isTaken) AgentsResult.Success(Unit) else AgentsResult.Failure(AgentsError.Transport)
            },
            catalog = object : VoiceLanguageCatalog {
                override suspend fun kept() = error("not asked")

                // The kept one, though its read failed
                override suspend fun load(sessionId: SessionId) = CatalogLoad(languages, isReadFailed = true)
            },
            dispatchers = CoroutineDispatchers(io = dispatcher, computation = dispatcher, main = dispatcher),
            clock = CallClock { currentTime },
            accountsOwedEnds = {
                assertThat(it).isSameInstanceAs(matrixClient)
                FakeOwedEnds()
            },
            ownAgents = FakeOwnAgents(),
        )
        val center = factory.create(matrixClient, A_ROOM_ID, FakeAgentCenterCall())
        center.reload()
        advanceUntilIdle()
        isTaken = false
        center.reload()
        advanceUntilIdle()
        assertThat(core.answers).containsExactly(
            1L to AgentCenterAnswer.Catalog(languages),
            2L to AgentCenterAnswer.Resumed(true),
            1L to AgentCenterAnswer.Catalog(languages),
            2L to AgentCenterAnswer.Resumed(false),
        ).inOrder()
        assertThat(edits.toSet()).containsExactly("a" to AgentEdit(isPaused = false))
        session.cancel()
        runCurrent()
        assertThat(core.isClosed).isTrue()
    }
}
