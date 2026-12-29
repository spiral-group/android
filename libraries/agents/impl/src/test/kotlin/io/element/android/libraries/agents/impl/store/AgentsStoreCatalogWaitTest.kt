/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.agents.impl.store

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.core.FailureCode
import io.element.android.libraries.agents.api.core.ReadOutcome
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.test.FakeAgentsCoreFactory
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.platformsync.test.CoreDelivery
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A tools catalog read right after the agent was added (G1, G2): the platform's 503 waits for the agent's join, and is retried once. */
class AgentsStoreCatalogWaitTest {
    private val delivery = CoreDelivery.OnDispatcher()
    private val cores = FakeAgentsCoreFactory(delivery = CoreDelivery(delivery))
    private val outcomes = mutableListOf<ReadOutcome>()
    private val asked = mutableListOf<Long>()

    /** Answers in order; the last one stands. */
    private var catalogAnswers = listOf<AgentPlatformResult<ResponseBody>>(notJoined())

    private val agentId = AgentId.of("ab-1")
    private val roomId = RoomId("!room:spiral.test")
    private val catalog = AgentsResource.ToolsCatalog(agentId, roomId)

    @Test
    fun `a catalog the platform says waits for the agent reads as joining until its answer`() = runTest {
        catalogAnswers = listOf(notJoined(), catalogBody())
        val store = createStore()
        val waiting = store.isWaitingForTheAgent(catalog)
        store.show(catalog)
        settle()
        assertThat(waiting.value).isTrue()
        assertThat(store.read(catalog).value).isEqualTo(AgentsRead.Loading)

        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(waiting.value).isFalse()
        assertThat(store.read(catalog).value.valueOrNull()).isEqualTo(aCatalog())
    }

    @Test
    fun `the room showing the agent joined ends the wait half a second later, before Retry-After`() = runTest {
        catalogAnswers = listOf(notJoined(), catalogBody())
        val store = createStore()
        store.roomAgentsChanged(roomId, emptySet())
        store.show(catalog)
        settle()
        // The agent's Matrix id isn't known here (no card, no room read): any agent's join wakes it
        advanceTimeBy(1.seconds)
        store.roomAgentsChanged(roomId, setOf(UserId(AGENT_MXID)))
        advanceTimeBy(600.milliseconds)
        runCurrent()

        assertThat(asked).hasSize(2)
        assertThat(asked[1] - asked[0]).isLessThan(1_600L)
        assertThat(store.read(catalog).value.valueOrNull()).isEqualTo(aCatalog())
    }

    @Test
    fun `another agent's join does not wake a read whose agent the room read names`() = runTest {
        catalogAnswers = listOf(roomBody(), notJoined(), catalogBody())
        val store = createStore()
        store.show(AgentsResource.RoomTools(roomId))
        settle()
        store.roomAgentsChanged(roomId, emptySet())
        store.show(catalog)
        settle()
        store.roomAgentsChanged(roomId, setOf(UserId("@agent-other:spiral.test")))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertThat(store.isWaitingForTheAgent(catalog).value).isTrue()

        store.roomAgentsChanged(roomId, setOf(UserId("@agent-other:spiral.test"), UserId(AGENT_MXID)))
        advanceTimeBy(600.milliseconds)
        runCurrent()
        assertThat(store.read(catalog).value.valueOrNull()).isEqualTo(aCatalog())
    }

    @Test
    fun `the room's first member list naming the agent ends a wait already on its way, half a second later`() = runTest {
        catalogAnswers = listOf(roomBody(), notJoined(), catalogBody())
        val store = createStore()
        store.show(AgentsResource.RoomTools(roomId))
        settle()
        // No member list yet: the read waits, and says the agent is joining
        store.show(catalog)
        settle()
        assertThat(store.isWaitingForTheAgent(catalog).value).isTrue()

        advanceTimeBy(1.seconds)
        store.roomAgentsChanged(roomId, setOf(UserId(AGENT_MXID)))
        advanceTimeBy(600.milliseconds)
        runCurrent()

        assertThat(asked).hasSize(2)
        assertThat(asked[1] - asked[0]).isLessThan(1_600L)
        assertThat(store.read(catalog).value.valueOrNull()).isEqualTo(aCatalog())
    }

    @Test
    fun `an arm's wait ends half a second after the room shows its agent joined, and says nothing of joining`() = runTest {
        catalogAnswers = listOf(roomBody())
        val store = createStore()
        store.show(AgentsResource.RoomTools(roomId))
        settle()
        store.roomAgentsChanged(roomId, emptySet())
        var endedAt = -1L
        launch {
            store.withAgentJoinWait(catalog) { wait -> wait(5.seconds) }
            endedAt = testScheduler.currentTime
        }
        advanceTimeBy(1.seconds)
        assertThat(store.isWaitingForTheAgent(catalog).value).isFalse()
        val joinedAt = testScheduler.currentTime
        store.roomAgentsChanged(roomId, setOf(UserId(AGENT_MXID)))
        advanceTimeBy(5.seconds)
        assertThat(endedAt - joinedAt).isEqualTo(500L)
    }

    @Test
    fun `an agent the room already shows joined is never said to be joining`() = runTest {
        catalogAnswers = listOf(roomBody(), notJoined(), catalogBody())
        val store = createStore()
        store.show(AgentsResource.RoomTools(roomId))
        settle()
        store.roomAgentsChanged(roomId, setOf(UserId(AGENT_MXID)))
        store.show(catalog)
        settle()

        assertThat(store.isWaitingForTheAgent(catalog).value).isFalse()
        // Its first wait ends after the grace, the room having seen the join already
        advanceTimeBy(500.milliseconds)
        runCurrent()
        assertThat(store.read(catalog).value.valueOrNull()).isEqualTo(aCatalog())
    }

    @Test
    fun `a catalog still refused after the service's retries reaches the core as failed after retries, with no retry of its own`() = runTest {
        catalogAnswers = listOf(notJoined())
        val store = createStore()
        store.show(catalog)
        settle()
        // 5 s each, three waits
        advanceTimeBy(15.seconds)
        runCurrent()
        assertThat(asked).hasSize(4)
        assertThat(outcomes).containsExactly(ReadOutcome.FailedAfterRetries(FailureCode("server_503")))
        assertThat(store.read(catalog).value).isEqualTo(AgentsRead.Failed(AgentsError.Server(503)))
        assertThat(store.isWaitingForTheAgent(catalog).value).isFalse()

        // The core's own waits would read it again after 2 s
        advanceTimeBy(60.seconds)
        runCurrent()
        assertThat(asked).hasSize(4)
    }

    @Test
    fun `a gone approval's 404 reaches the core as not found and a 403 as forbidden, the two names the core never retries`() = runTest {
        catalogAnswers = listOf(
            AgentPlatformResult.Failure(AgentPlatformError.Http(404, ProblemDetails(type = "/errors/approval-not-found", status = 404))),
        )
        val store = createStore()
        store.show(catalog)
        settle()
        assertThat(outcomes).containsExactly(ReadOutcome.Failed(FailureCode.NotFound))
        // The store keeps its own error, which the approval card words
        assertThat(store.read(catalog).value).isEqualTo(AgentsRead.Failed(AgentsError.ApprovalNotFound))

        outcomes.clear()
        catalogAnswers = listOf(AgentPlatformResult.Failure(AgentPlatformError.Http(403)))
        store.refresh(catalog)
        settle()
        assertThat(outcomes).containsExactly(ReadOutcome.Failed(FailureCode.Forbidden))
        assertThat(FailureCode.Forbidden.name).isEqualTo("forbidden")
        assertThat(FailureCode.NotFound.name).isEqualTo("not_found")
    }

    @Test
    fun `any other failure stays a failure the core retries`() = runTest {
        catalogAnswers = listOf(AgentPlatformResult.Failure(AgentPlatformError.Http(503, retryAfter = 5.seconds)))
        val store = createStore()
        store.show(catalog)
        settle()
        assertThat(asked).hasSize(1)
        assertThat(outcomes).containsExactly(ReadOutcome.Failed(FailureCode("server_503")))
        assertThat(store.isWaitingForTheAgent(catalog).value).isFalse()

        advanceTimeBy(2.seconds)
        runCurrent()
        assertThat(asked).hasSize(2)
    }

    private fun TestScope.settle() {
        advanceTimeBy(50.milliseconds)
        runCurrent()
    }

    private fun TestScope.createStore(): DefaultAgentsStore {
        delivery.dispatcher = StandardTestDispatcher(testScheduler)
        val tools = FakeToolsApi(
            getToolsCatalogResult = { _, _ ->
                asked += testScheduler.currentTime
                nextAnswer()
            },
            getRoomToolsResult = { nextAnswer() },
        )
        val rules = FakeRoomToolsRules(
            parseRoomToolsResult = { if (it == ROOM_BODY) aRoomRead() else null },
            parseCatalogResult = { if (it == CATALOG_BODY) aCatalog() else null },
        )
        return DefaultAgentsStore(
            sessionCoroutineScope = backgroundScope,
            dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = false),
            reader = AgentsReader(FakeAgentPlatformClient(tools = tools), rules, FakeOwnAgents(), testCoroutineDispatchers()),
            coreFactory = { effects ->
                cores.create(effects).also {
                    cores.latest.scriptedVerdict = { resource, outcome ->
                        if (resource == catalog.key) outcomes += outcome
                        null
                    }
                }
            },
        )
    }

    private fun nextAnswer(): AgentPlatformResult<ResponseBody> {
        val answer = catalogAnswers.first()
        if (catalogAnswers.size > 1) catalogAnswers = catalogAnswers.drop(1)
        return answer
    }

    private fun notJoined(): AgentPlatformResult<ResponseBody> = AgentPlatformResult.Failure(
        AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable", status = 503), retryAfter = 5.seconds)
    )

    private fun catalogBody(): AgentPlatformResult<ResponseBody> = AgentPlatformResult.Success(CATALOG_BODY.toResponseBody(JSON))

    private fun roomBody(): AgentPlatformResult<ResponseBody> = AgentPlatformResult.Success(ROOM_BODY.toResponseBody(JSON))

    private fun aCatalog() = ToolCatalog(
        availableToolKinds = listOf("translate"),
        textLanguages = emptyList(),
        voiceLanguages = emptyList(),
        aiConsentKinds = setOf(RoomToolKind.Translate),
    )

    private fun aRoomRead() = RoomToolsRead(
        roomId = roomId,
        agents = persistentListOf(
            RoomToolsAgent(agentId, AGENT_MXID, "Nova", ownerMatrixUserId = "@me:spiral.test", isMine = true, tools = persistentListOf()),
        ),
    )

    private companion object {
        const val AGENT_MXID = "@assistant-nova:spiral.test"
        const val ROOM_BODY = """{"room_id":"!room:spiral.test","agents":[]}"""
        const val CATALOG_BODY = """{"available_tool_kinds":["translate"]}"""
        val JSON = "application/json".toMediaType()
    }
}
