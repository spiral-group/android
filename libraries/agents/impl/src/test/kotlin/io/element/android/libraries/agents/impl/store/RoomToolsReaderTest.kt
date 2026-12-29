/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.store

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AgentSpaceDetailResponse
import io.element.android.libraries.agentplatform.api.model.AgentSpaceSummaryResponse
import io.element.android.libraries.agentplatform.api.model.ListAgentSpacesResponse
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeAgentSpacesApi
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.impl.aSpaceDetail
import io.element.android.libraries.agents.impl.aSpaceSummary
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** The room tools' reads: the app makes the requests and its retry, the SDK's rules read the bodies (their vectors prove the reading). */
class RoomToolsReaderTest {
    @Test
    fun `a room's body is read by the SDK's rules, whose read is the answer`() = runTest {
        val read = RoomToolsRead(RoomId(ROOM), persistentListOf())
        val bodies = mutableListOf<String>()
        val reader = reader(
            FakeToolsApi(getRoomToolsResult = { room ->
                assertThat(room).isEqualTo(ROOM)
                AgentPlatformResult.Success(body(ROOM_BODY))
            }),
            FakeRoomToolsRules(parseRoomToolsResult = { body -> read.also { bodies += body } }),
        )

        assertThat(reader.read(AgentsResourceKey.RoomTools(ROOM), limit = null).value()).isSameInstanceAs(read)
        assertThat(bodies).containsExactly(ROOM_BODY)
    }

    @Test
    fun `a body the rules can't read is a failed read, never a room without agents`() = runTest {
        val reader = reader(
            FakeToolsApi(getRoomToolsResult = { AgentPlatformResult.Success(body("<html>")) }),
            FakeRoomToolsRules(parseRoomToolsResult = { null }),
        )

        assertThat(reader.read(AgentsResourceKey.RoomTools(ROOM), limit = null)).isEqualTo(AgentsAnswer.Failed(AgentsError.Transport))
    }

    @Test
    fun `a catalog's body is read by the SDK's rules`() = runTest {
        val reader = reader(
            FakeToolsApi(getToolsCatalogResult = { agent, room ->
                assertThat(agent to room).isEqualTo("ab-1" to ROOM)
                AgentPlatformResult.Success(body(CATALOG_BODY))
            }),
            FakeRoomToolsRules(parseCatalogResult = { body -> aCatalog().takeIf { body == CATALOG_BODY } }),
        )

        assertThat(reader.read(AgentsResourceKey.ToolsCatalog("ab-1", ROOM), limit = null).value()).isEqualTo(aCatalog())
    }

    @Test
    fun `a catalog asked before the agent joined is read up to three more times after Retry-After, then fails after retries`() = runTest {
        val notJoined = AgentPlatformResult.Failure(
            AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable"), retryAfter = 5.seconds)
        )
        val asked = mutableListOf<Long>()
        var answers = listOf<() -> AgentPlatformResult<ResponseBody>>({ notJoined }, { AgentPlatformResult.Success(body(CATALOG_BODY)) })
        val reader = reader(
            FakeToolsApi(getToolsCatalogResult = { _, _ ->
                asked += testScheduler.currentTime
                answers.first().also { answers = answers.drop(1) }()
            }),
            FakeRoomToolsRules(parseCatalogResult = { aCatalog() }),
        )

        assertThat(reader.read(AgentsResourceKey.ToolsCatalog("ab-1", ROOM), limit = null).value()).isEqualTo(aCatalog())
        // Not before the server said
        assertThat(asked).containsExactly(1L, 5_002L).inOrder()

        asked.clear()
        answers = List(4) { { notJoined } } + { AgentPlatformResult.Success(body(CATALOG_BODY)) }
        assertThat(reader.read(AgentsResourceKey.ToolsCatalog("ab-1", ROOM), limit = null))
            .isEqualTo(AgentsAnswer.Failed(AgentsError.Server(503), isAfterRetries = true))
        // Three more: then the screen's Try again is the person's
        assertThat(asked).hasSize(4)
    }

    @Test
    fun `a proxy's bare 503 of a catalog is not tried again, and the core may retry it`() = runTest {
        var asked = 0
        val reader = reader(FakeToolsApi(getToolsCatalogResult = { _, _ ->
            asked++
            AgentPlatformResult.Failure(AgentPlatformError.Http(503, retryAfter = 5.seconds))
        }))
        assertThat(reader.read(AgentsResourceKey.ToolsCatalog("ab-1", ROOM), limit = null))
            .isEqualTo(AgentsAnswer.Failed(AgentsError.Server(503), isAfterRetries = false))
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `a failed read of a room is a failure, never a room without agents`() = runTest {
        val reader = reader(FakeToolsApi(getRoomToolsResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(403)) }))

        val answer = reader.read(AgentsResourceKey.RoomTools(ROOM), limit = null)

        assertThat(answer).isEqualTo(AgentsAnswer.Failed(AgentsError.Forbidden))
    }

    @Test
    fun `a space the directory says is empty is neither read nor failed`() = runTest {
        val reader = AgentsReader(
            FakeAgentPlatformClient(
                agentSpaces = FakeAgentSpacesApi(
                    listMyAgentSpacesResult = {
                        AgentPlatformResult.Success(
                            ListAgentSpacesResponse(
                                provisioningStatus = "ready",
                                spaces = listOf(aSpaceSummary(id = "full"), aSpaceSummary(id = "empty").copy(agentCount = 0))
                            )
                        )
                    },
                    // A read of the empty one would fail
                    fetchMyAgentSpaceResult = { id ->
                        if (id == "full") {
                            AgentPlatformResult.Success(aSpaceDetail(id))
                        } else {
                            AgentPlatformResult.Failure(AgentPlatformError.Http(500))
                        }
                    },
                ),
            ),
            FakeRoomToolsRules(),
            FakeOwnAgents(),
            testCoroutineDispatchers(),
        )

        val spaces = reader.read(AgentsResourceKey.Spaces, limit = null).value() as AgentSpaces

        assertThat(spaces.failedSpaceIds).isEmpty()
        assertThat(spaces.spaces.map { it.id to it.agents?.size }).containsExactly("full" to 1, "empty" to 0).inOrder()
    }

    @Test
    fun `every read of the spaces keeps my own assistants, and one that failed keeps what was known`() = runTest {
        val ownAgents = FakeOwnAgents()
        val failure = AgentPlatformResult.Failure(AgentPlatformError.Http(500))
        val personal = aSpaceSummary(id = "p").copy(kind = "solo")
        suspend fun read(spaces: List<AgentSpaceSummaryResponse>?, detail: AgentPlatformResult<AgentSpaceDetailResponse> = failure) = AgentsReader(
            FakeAgentPlatformClient(
                agentSpaces = FakeAgentSpacesApi(
                    listMyAgentSpacesResult = {
                        spaces?.let { AgentPlatformResult.Success(ListAgentSpacesResponse(provisioningStatus = "ready", spaces = it)) } ?: failure
                    },
                    fetchMyAgentSpaceResult = { detail },
                ),
            ),
            FakeRoomToolsRules(),
            ownAgents,
            testCoroutineDispatchers(),
        ).read(AgentsResourceKey.Spaces, limit = null)
        read(spaces = null)
        read(listOf(personal))
        assertThat(ownAgents.userIds).isNull()
        val card = aSpaceDetail("p").agents.first()
        val mine = card.copy(kind = "personal_assistant", matrixUserId = "@assistant-me-2:spiral.md")
        // As a call reads the same answer: a role isn't mine to have in a call, and what an ID is, is Rust's to say
        val agents = listOf(mine, card.copy(kind = "role"), mine.copy(matrixUserId = "nobody"))
        read(listOf(personal), AgentPlatformResult.Success(aSpaceDetail("p").copy(agents = agents)))
        assertThat(ownAgents.userIds).containsExactly("@assistant-me-2:spiral.md", "nobody")
        read(spaces = null)
        read(listOf(personal))
        assertThat(ownAgents.userIds).containsExactly("@assistant-me-2:spiral.md", "nobody")
        read(listOf(personal.copy(agentCount = 0)))
        assertThat(ownAgents.userIds).isEmpty()
    }

    private fun aCatalog() = ToolCatalog(
        availableToolKinds = listOf("translate"),
        textLanguages = emptyList(),
        voiceLanguages = emptyList(),
        aiConsentKinds = setOf(RoomToolKind.Translate),
    )

    private fun body(text: String) = text.toResponseBody("application/json".toMediaType())

    private fun TestScope.reader(tools: FakeToolsApi, rules: FakeRoomToolsRules = FakeRoomToolsRules()) =
        AgentsReader(FakeAgentPlatformClient(tools = tools), rules, FakeOwnAgents(), testCoroutineDispatchers())

    private fun AgentsAnswer.value(): Any = (this as AgentsAnswer.Read).value(null)

    private companion object {
        const val ROOM = "!room:spiral.test"
        const val ROOM_BODY = """{"room_id":"!room:spiral.test","agents":[]}"""
        const val CATALOG_BODY = """{"available_tool_kinds":["translate"]}"""
    }
}
