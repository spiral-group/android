/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.data

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.ToolAnswer
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ArmToolRequest
import io.element.android.libraries.agentplatform.api.model.ControlSetResponse
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DefaultRoomToolsWriterTest {
    private val store = FakeAgentsStore()

    /** What the SDK's rules were asked of a refusal: its status, its type and the tool's kind. */
    private val refusals = mutableListOf<Triple<Int, String?, RoomToolKind?>>()
    private val rules = FakeRoomToolsRules(writeErrorResult = { status, type, kind ->
        refusals += Triple(status, type, kind)
        if (status >= 500) ToolWriteError.Server else ToolWriteError.Duplicate
    })

    @Test
    fun `a new tool is one POST of the body the SDK's rules write, and the room is read again`() = runTest {
        val requests = mutableListOf<ArmToolRequest>()
        val asked = mutableListOf<Triple<ToolParams, ToolTrigger, String?>>()
        val rules = FakeRoomToolsRules(armBodyResult = { params, trigger, replaces ->
            asked += Triple(params, trigger, replaces)
            """{"params":{"kind":"translate","target_language":"uk"},"trigger":{"kind":"on_message","sender_scope":"owner_only"}}"""
        })
        val writer = writer(
            FakeToolsApi(postToolResult = { agent, room, body ->
                requests += body
                check(agent == "ab" && room == ROOM.value)
                applied
            }),
            rules,
        )

        val result = writer.arm(AGENT, ROOM, ToolParams.Translate("uk"), ToolTrigger.OnMessage(AudienceScope.OwnerOnly), replacesToolId = null)

        assertThat(result).isEqualTo(ToolWriteResult.Done)
        assertThat(asked).containsExactly(Triple(ToolParams.Translate("uk"), ToolTrigger.OnMessage(AudienceScope.OwnerOnly), null))
        val body = requests.single()
        assertThat(body.params).isEqualTo(Json.parseToJsonElement("""{"kind":"translate","target_language":"uk"}"""))
        assertThat(body.trigger).isEqualTo(Json.parseToJsonElement("""{"kind":"on_message","sender_scope":"owner_only"}"""))
        assertThat(body.replacesToolId).isNull()
        assertThat(store.reread).containsExactly(AgentsResource.RoomTools(ROOM))
    }

    @Test
    fun `an edit is one POST that names the tool it replaces`() = runTest {
        val requests = mutableListOf<ArmToolRequest>()
        val writer = writer(FakeToolsApi(postToolResult = { _, _, body ->
            requests += body
            applied
        }))

        writer.arm(AGENT, ROOM, ToolParams.Simplify, ToolTrigger.OnMessage(AudienceScope.Anyone), replacesToolId = "t1")

        assertThat(requests.single().replacesToolId).isEqualTo("t1")
    }

    @Test
    fun `a refusal is the SDK's reading of its status, its type and the tool's kind, never its words`() = runTest {
        fun refusal(status: Int, type: String?) = FakeToolsApi(
            postToolResult = { _, _, _ ->
                AgentPlatformResult.Failure(AgentPlatformError.Http(status, ProblemDetails(type = type, detail = "tool-cap-reached, really")))
            },
        )
        suspend fun armWith(api: FakeToolsApi, params: ToolParams = ToolParams.Simplify) =
            writer(api).arm(AGENT, ROOM, params, ToolTrigger.OnMessage(AudienceScope.Anyone), null)

        assertThat(armWith(refusal(409, "/errors/tool-duplicate"))).isEqualTo(ToolWriteResult.Refused(ToolWriteError.Duplicate))
        armWith(refusal(422, "/errors/tool-does-not-fire-here"), ToolParams.CallSummary)
        armWith(refusal(409, null))
        val offline = FakeToolsApi(postToolResult = { _, _, _ -> AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", false)) })
        armWith(offline)
        assertThat(refusals).containsExactly(
            Triple(409, "/errors/tool-duplicate", RoomToolKind.Simplify),
            Triple(422, "/errors/tool-does-not-fire-here", RoomToolKind.CallSummary),
            Triple(409, null, RoomToolKind.Simplify),
            // No answer is status 0
            Triple(0, null, RoomToolKind.Simplify),
        ).inOrder()
        assertThat(store.reread).isEmpty()
    }

    @Test
    fun `an arm refused before the agent joined is sent up to three more times after Retry-After, then fails as any arm`() = runTest {
        val notJoined = AgentPlatformResult.Failure(AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable"), retryAfter = 5.seconds))
        val sent = mutableListOf<Long>()
        var answers = listOf(notJoined, applied)
        val writer = writer(FakeToolsApi(postToolResult = { _, _, _ ->
            sent += testScheduler.currentTime
            answers.first().also { answers = answers.drop(1) }
        }))
        suspend fun arm() = writer.arm(AGENT, ROOM, ToolParams.Simplify, ToolTrigger.OnMessage(AudienceScope.Anyone), null)

        assertThat(arm()).isEqualTo(ToolWriteResult.Done)
        assertThat(sent).containsExactly(1L, 5_002L).inOrder()

        sent.clear()
        answers = listOf(notJoined, notJoined, notJoined, notJoined, applied)
        assertThat(arm()).isEqualTo(ToolWriteResult.Refused(ToolWriteError.Server))
        assertThat(sent).hasSize(4)
    }

    @Test
    fun `an arm refused before the agent joined waits through the store's join wait, which the room's word of the join cuts short`() = runTest {
        val notJoined = AgentPlatformResult.Failure(AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable"), retryAfter = 5.seconds))
        val waited = mutableListOf<Pair<AgentsResource.ToolsCatalog, Duration>>()
        // The agent joins a second in: the store ends the wait half a second later
        val store = FakeAgentsStore(agentJoinWaitResult = { resource, duration ->
            waited += resource to duration
            delay(1_500.milliseconds)
        })
        val sent = mutableListOf<Long>()
        var answers = listOf(notJoined, applied)
        val writer = writer(FakeToolsApi(postToolResult = { _, _, _ ->
            sent += testScheduler.currentTime
            answers.first().also { answers = answers.drop(1) }
        }), store = store)

        assertThat(writer.arm(AGENT, ROOM, ToolParams.Simplify, ToolTrigger.OnMessage(AudienceScope.Anyone), null)).isEqualTo(ToolWriteResult.Done)
        assertThat(waited).containsExactly(AgentsResource.ToolsCatalog(AGENT, ROOM) to 5.seconds)
        assertThat(sent).containsExactly(1L, 1_502L).inOrder()
    }

    @Test
    fun `a proxy's bare 503 is not sent again`() = runTest {
        var sent = 0
        val writer = writer(FakeToolsApi(postToolResult = { _, _, _ ->
            sent++
            AgentPlatformResult.Failure(AgentPlatformError.Http(503, retryAfter = 5.seconds))
        }))
        assertThat(writer.arm(AGENT, ROOM, ToolParams.Simplify, ToolTrigger.OnMessage(AudienceScope.Anyone), null))
            .isEqualTo(ToolWriteResult.Refused(ToolWriteError.Server))
        assertThat(sent).isEqualTo(1)
    }

    @Test
    fun `an arm left while it waits to be sent again sends nothing more`() = runTest {
        val notJoined = AgentPlatformResult.Failure(AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable"), retryAfter = 5.seconds))
        var sent = 0
        val writer = writer(FakeToolsApi(postToolResult = { _, _, _ ->
            sent++
            notJoined
        }))
        val arming = launch { writer.arm(AGENT, ROOM, ToolParams.Simplify, ToolTrigger.OnMessage(AudienceScope.Anyone), null) }
        advanceTimeBy(2.seconds)
        // The form closed
        arming.cancel()
        advanceTimeBy(30.seconds)
        assertThat(sent).isEqualTo(1)
    }

    @Test
    fun `a kind newer than this build is never armed`() = runTest {
        val writer = writer(FakeToolsApi())

        val result = writer.arm(AGENT, ROOM, ToolParams.Unknown("teleport"), ToolTrigger.OnMessage(AudienceScope.Anyone), null)

        assertThat(result).isEqualTo(ToolWriteResult.Refused(ToolWriteError.Unknown))
    }

    @Test
    fun `a turn off has the general words only`() = runTest {
        val writer = writer(
            FakeToolsApi(
                deleteToolResult = { _, _, _ ->
                    AgentPlatformResult.Failure(AgentPlatformError.Http(409, ProblemDetails(type = "/errors/tool-cap-reached")))
                },
            )
        )

        assertThat(writer.turnOff(AGENT, ROOM, "t1")).isEqualTo(ToolWriteResult.Refused(ToolWriteError.Duplicate))
        // No kind: the SDK's general words
        assertThat(refusals).containsExactly(Triple(409, "/errors/tool-cap-reached", null))
    }

    @Test
    fun `a turn off that the server took reads the room again`() = runTest {
        val ids = mutableListOf<String>()
        val writer = writer(FakeToolsApi(deleteToolResult = { _, _, tool ->
            ids += tool
            applied
        }))

        assertThat(writer.turnOff(AGENT, ROOM, "t1")).isEqualTo(ToolWriteResult.Done)
        assertThat(ids).containsExactly("t1")
        assertThat(store.reread).containsExactly(AgentsResource.RoomTools(ROOM))
    }

    @Test
    fun `a turn-off for the SDK to read hands over what came back as it is, and the room is read again once it was taken`() = runTest {
        var answer: AgentPlatformResult<ResponseBody?> = AgentPlatformResult.Success("""{"status":"awaiting_consent"}""".toResponseBody(), status = 202)
        val writer = writer(FakeToolsApi(deleteToolRawResult = { _, _, _ -> answer }))
        assertThat(writer.turnOffAnswer(AGENT, ROOM, "t1")).isEqualTo(ToolAnswer(202, """{"status":"awaiting_consent"}"""))
        assertThat(store.reread).containsExactly(AgentsResource.RoomTools(ROOM))
        answer = AgentPlatformResult.Failure(AgentPlatformError.Http(404, body = "not here"))
        assertThat(writer.turnOffAnswer(AGENT, ROOM, "t1")).isEqualTo(ToolAnswer(404, "not here"))
        answer = AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", mayHaveBeenSent = true))
        assertThat(writer.turnOffAnswer(AGENT, ROOM, "t1")).isEqualTo(ToolAnswer(0, ""))
        assertThat(store.reread).hasSize(1)
    }

    @Test
    fun `removing an agent says whether it left`() = runTest {
        val left =
            DefaultRoomToolsWriter(FakeAgentPlatformClient(), FakeAgentsRepository(leaveRoomResult = { _, _ -> AgentsResult.Success(Unit) }), store, rules)
        val stayed =
            DefaultRoomToolsWriter(
                FakeAgentPlatformClient(),
                FakeAgentsRepository(leaveRoomResult = { _, _ -> AgentsResult.Failure(AgentsError.Validation) }),
                store,
                rules,
            )

        assertThat(left.removeAgent(AGENT, ROOM)).isTrue()
        assertThat(stayed.removeAgent(AGENT, ROOM)).isFalse()
    }

    private fun writer(tools: FakeToolsApi, rules: FakeRoomToolsRules = this.rules, store: FakeAgentsStore = this.store) =
        DefaultRoomToolsWriter(FakeAgentPlatformClient(tools = tools), FakeAgentsRepository(), store, rules)

    private companion object {
        val AGENT = AgentId.of("AB")
        val ROOM = RoomId("!room:spiral.test")
        val applied = AgentPlatformResult.Success(ControlSetResponse(actionLogId = "log", status = "applied"))
    }
}
