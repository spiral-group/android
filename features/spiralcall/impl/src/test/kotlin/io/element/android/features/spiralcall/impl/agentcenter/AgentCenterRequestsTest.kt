/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AgentCardResponse
import io.element.android.libraries.agentplatform.api.model.AgentSpaceDetailResponse
import io.element.android.libraries.agentplatform.api.model.AgentSpaceSummaryResponse
import io.element.android.libraries.agentplatform.api.model.ListAgentSpacesResponse
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeAgentSpacesApi
import io.element.android.libraries.agentplatform.test.rest.FakeSessionControlsApi
import io.element.android.libraries.agentplatform.test.rest.FakeVoiceSessionsApi
import io.element.android.libraries.agents.api.OwnAgents
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterOwnAgent
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.test.A_ROOM_ID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.RequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class AgentCenterRequestsTest {
    @Test
    fun `each request goes to its operation, and its answer comes back as it came`() = runTest {
        val client = FakeAgentPlatformClient(
            agentSpaces = FakeAgentSpacesApi(fetchAgentUsageRawResult = { ok("usage $it") }),
            sessionControls = FakeSessionControlsApi(
                getSessionControlsRawResult = { ok("controls $it") },
                putSessionControlRawResult = { session, control, body -> ok("put $session $control ${body.contentType()} ${body.text()}") },
            ),
            voiceSessions = FakeVoiceSessionsApi(
                attachRawResult = { agent, body -> ok("attach $agent ${body.contentType()} ${body.text()}", status = 202) },
                joinCheckRawResult = { agent, room -> ok("check $agent $room") },
                listForOwnerRawResult = { limit, cursor -> ok("list $limit $cursor") },
                fetchSessionRawResult = { ok("session $it") },
                endOrPurgeRawResult = { session, purge ->
                    assertThat(session to purge).isEqualTo("s" to null)
                    AgentPlatformResult.Success(null, 204)
                },
            ),
        )
        val requests = createRequests(client)
        val answers = mapOf(
            AgentCenterRequest.ListSessions to (200 to "list 50 null"),
            AgentCenterRequest.ReadControls("s") to (200 to "controls s"),
            AgentCenterRequest.PutControl("s", "summary", """{"a":1}""") to (200 to """put s summary application/json {"a":1}"""),
            AgentCenterRequest.ReadProgress("s") to (200 to "session s"),
            AgentCenterRequest.JoinCheck("a") to (200 to "check a $A_ROOM_ID"),
            AgentCenterRequest.Attach("a", "{}") to (202 to "attach a application/json {}"),
            AgentCenterRequest.End("s") to (204 to ""),
            AgentCenterRequest.ReadUsage("a") to (200 to "usage a"),
        )
        answers.forEach { (request, answer) ->
            assertThat(requests.answer(request)).isEqualTo(AgentCenterAnswer.Http(answer.first, answer.second))
        }
    }

    @Test
    fun `a refusal keeps its status, its body and the seconds it asked to wait`() = runTest {
        val body = """{"type":"/errors/recording-covered","recording_agent":"@assistant-x:spiral.md"}"""
        val client = FakeAgentPlatformClient(
            sessionControls = FakeSessionControlsApi(putSessionControlRawResult = { _, _, _ -> refused(409, body = body) }),
        )
        assertThat(createRequests(client).answer(AgentCenterRequest.PutControl("s", "recording", "{}")))
            .isEqualTo(AgentCenterAnswer.Http(409, body, retryAfterS = 1))
    }

    @Test
    fun `no answer is status 0, whatever took it`() = runTest {
        listOf(
            AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false),
            // OkHttp's own «Canceled», of a request nobody here cancelled
            AgentPlatformError.Network("IOException", mayHaveBeenSent = true),
            AgentPlatformError.NoPlatform(),
            AgentPlatformError.InvalidRequest("IllegalArgumentException"),
            AgentPlatformError.Decoding("no body"),
        ).forEach { error ->
            val client = FakeAgentPlatformClient(voiceSessions = FakeVoiceSessionsApi(endOrPurgeRawResult = { _, _ -> AgentPlatformResult.Failure(error) }))
            assertThat(createRequests(client).answer(AgentCenterRequest.End("s"))).isEqualTo(AgentCenterAnswer.Http(0, ""))
        }
    }

    @Test
    fun `a 503 or a 429 on the controls' read is Rust's at once`() = runTest {
        listOf(503, 429).forEach { status ->
            var count = 0
            val client = FakeAgentPlatformClient(
                sessionControls = FakeSessionControlsApi(getSessionControlsRawResult = {
                    count++
                    refused(status, problemType = SERVICE_UNAVAILABLE, body = "wait")
                }),
            )
            val start = currentTime
            assertThat(createRequests(client).answer(AgentCenterRequest.ReadControls("s"))).isEqualTo(AgentCenterAnswer.Http(status, "wait", retryAfterS = 1))
            assertThat(count).isEqualTo(1)
            // The fake's own moment, and no wait
            assertThat(currentTime - start).isLessThan(100)
        }
    }

    @Test
    fun `the platform's 503 on a control's write is waited out by the app, a proxy's isn't`() = runTest {
        var count = 0
        fun client(problemType: String?, isOkAfter: Int) = FakeAgentPlatformClient(
            sessionControls = FakeSessionControlsApi(putSessionControlRawResult = { _, _, _ ->
                if (count++ >= isOkAfter) ok("written") else refused(503, problemType, body = "wait")
            }),
        )
        val write = AgentCenterRequest.PutControl("s", "translation", "{}")
        assertThat(createRequests(client(SERVICE_UNAVAILABLE, isOkAfter = 2)).answer(write)).isEqualTo(AgentCenterAnswer.Http(200, "written"))
        assertThat(count).isEqualTo(3)
        count = 0
        // Four times in all, and the last answer is Rust's
        assertThat(createRequests(client(SERVICE_UNAVAILABLE, isOkAfter = 9)).answer(write)).isEqualTo(AgentCenterAnswer.Http(503, "wait", retryAfterS = 1))
        assertThat(count).isEqualTo(4)
        count = 0
        assertThat(createRequests(client(problemType = null, isOkAfter = 1)).answer(write)).isEqualTo(AgentCenterAnswer.Http(503, "wait", retryAfterS = 1))
        assertThat(count).isEqualTo(1)
    }

    @Test
    fun `my agents are the personal space's assistants, in any state`() = runTest {
        val asked = mutableListOf<String>()
        val client = client(spaces = listOf(aSpace("c", "company"), aSpace("p", "solo"))) {
            asked += it
            AgentPlatformResult.Success(aDetail(aCard("1"), aCard("2", kind = "role"), aCard("3", state = "suspended")))
        }
        assertThat(createRequests(client).answer(AgentCenterRequest.ListOwnAgents)).isEqualTo(
            AgentCenterAnswer.OwnAgents(listOf(anOwnAgent("1", "active"), anOwnAgent("3", "suspended")))
        )
        assertThat(asked).containsExactly("p")
    }

    @Test
    fun `no personal space yet is no agents, and either read failing is no list`() = runTest {
        val failure = AgentPlatformResult.Failure(AgentPlatformError.Http(500))
        assertThat(createRequests(client(listOf(aSpace("c", "company"))) { error("not asked") }).answer(AgentCenterRequest.ListOwnAgents))
            .isEqualTo(AgentCenterAnswer.OwnAgents(emptyList()))
        assertThat(createRequests(client(listOf(aSpace("p", "solo"))) { failure }).answer(AgentCenterRequest.ListOwnAgents))
            .isEqualTo(AgentCenterAnswer.OwnAgents(null))
        val noDirectory = FakeAgentPlatformClient(agentSpaces = FakeAgentSpacesApi(listMyAgentSpacesResult = { failure }))
        assertThat(createRequests(noDirectory).answer(AgentCenterRequest.ListOwnAgents)).isEqualTo(AgentCenterAnswer.OwnAgents(null))
    }

    @Test
    fun `a read of my agents is kept for the next call, and one that failed keeps what was known`() = runTest {
        val kept = FakeOwnAgents()
        val failure = AgentPlatformResult.Failure(AgentPlatformError.Http(500))
        suspend fun read(client: AgentPlatformClient) = createRequests(client, ownAgents = kept).answer(AgentCenterRequest.ListOwnAgents)
        read(client(listOf(aSpace("p", "solo"))) { failure })
        assertThat(kept.userIds).isNull()
        val agents = aDetail(aCard("1"), aCard("2", kind = "role"), aCard("3").copy(matrixUserId = "nobody"))
        read(client(listOf(aSpace("p", "solo"))) { AgentPlatformResult.Success(agents) })
        val mine = anOwnAgent("1", "active").userId
        // What an ID is, is Rust's to say
        assertThat(kept.userIds).containsExactly(mine, "nobody")
        read(client(listOf(aSpace("p", "solo"))) { failure })
        assertThat(kept.userIds).containsExactly(mine, "nobody")
        read(client(listOf(aSpace("c", "company"))) { error("not asked") })
        assertThat(kept.userIds).isEmpty()
    }

    @Test
    fun `the catalog and the resume are the app's own`() = runTest {
        val catalog = listOf(VoiceLanguage("uk", "Ukrainian"))
        val resumed = mutableListOf<String>()
        val requests = AgentCenterRequests(
            client = FakeAgentPlatformClient(),
            roomId = A_ROOM_ID,
            readCatalog = { catalog },
            resume = { resumed.add(it) },
            ownAgents = FakeOwnAgents(),
            owedEnds = FakeOwedEnds(),
        )
        assertThat(requests.answer(AgentCenterRequest.ReadCatalog)).isEqualTo(AgentCenterAnswer.Catalog(catalog))
        assertThat(requests.answer(AgentCenterRequest.Resume("a"))).isEqualTo(AgentCenterAnswer.Resumed(true))
        assertThat(resumed).containsExactly("a")
        assertThat(createRequests(FakeAgentPlatformClient()).answer(AgentCenterRequest.ReadCatalog)).isEqualTo(AgentCenterAnswer.Catalog(null))
    }

    @Test
    fun `an add goes after what is owed, and a removal says when the server wants it again`() = runTest {
        val owed = FakeOwedEnds()
        val client = FakeAgentPlatformClient(voiceSessions = FakeVoiceSessionsApi(attachRawResult = { agent, _ ->
            owed.asked += "attached $agent"
            ok("", status = 202)
        }))
        createRequests(client, owed).answer(AgentCenterRequest.Attach("a", "{}"))
        assertThat(owed.asked).containsExactly("add", "attached a").inOrder()

        assertThat(refused(429, body = "wait").toEndAnswer()).isEqualTo(EndAnswer(429, "wait", retryAfter = "1"))
        assertThat(AgentPlatformResult.Failure(AgentPlatformError.Http(500)).toEndAnswer()).isEqualTo(EndAnswer(500))
        assertThat(AgentPlatformResult.Success(null, 204).toEndAnswer()).isEqualTo(EndAnswer(204))
    }

    private fun createRequests(client: AgentPlatformClient, owedEnds: OwedEnds = FakeOwedEnds(client), ownAgents: OwnAgents = FakeOwnAgents()) =
        AgentCenterRequests(client, A_ROOM_ID, readCatalog = { null }, resume = { false }, ownAgents = ownAgents, owedEnds = owedEnds)

    private fun ok(body: String, status: Int = 200) = AgentPlatformResult.Success(body.toResponseBody(), status)

    private fun refused(status: Int, problemType: String? = null, body: String = "") = AgentPlatformResult.Failure(
        AgentPlatformError.Http(status, problemType?.let { ProblemDetails(type = it) }, retryAfter = 1.seconds, body = body)
    )

    private fun client(
        spaces: List<AgentSpaceSummaryResponse>,
        detail: (String) -> AgentPlatformResult<AgentSpaceDetailResponse>,
    ) = FakeAgentPlatformClient(
        agentSpaces = FakeAgentSpacesApi(
            listMyAgentSpacesResult = { AgentPlatformResult.Success(ListAgentSpacesResponse(provisioningStatus = "idle", spaces = spaces)) },
            fetchMyAgentSpaceResult = detail,
        ),
    )

    private fun aSpace(id: String, kind: String) = AgentSpaceSummaryResponse(agentCount = 1, kind = kind, name = id, orgId = id)

    private fun aDetail(vararg agents: AgentCardResponse) =
        AgentSpaceDetailResponse(agents = agents.toList(), kind = "solo", name = "p", orgId = "p", ownerUserId = "@me:spiral.md")

    private fun aCard(id: String, kind: String = "personal_assistant", state: String = "active") = AgentCardResponse(
        activeToolCount = 0,
        agentId = id,
        displayName = "Agent $id",
        kind = kind,
        lastActiveAt = Instant.fromEpochSeconds(0),
        lifecycleState = state,
        matrixUserId = "@assistant-$id:spiral.md",
        paused = state == "suspended",
        presence = "online",
        roomCount = 0,
        visibility = "private",
        avatarMxc = "mxc://a/$id",
    )

    private fun anOwnAgent(id: String, state: String) =
        AgentCenterOwnAgent(id = id, userId = "@assistant-$id:spiral.md", displayName = "Agent $id", avatarUrl = "mxc://a/$id", lifecycleState = state)

    private companion object {
        const val SERVICE_UNAVAILABLE = "/errors/service-unavailable"
    }
}

internal fun RequestBody.text(): String = Buffer().also { writeTo(it) }.readUtf8()
