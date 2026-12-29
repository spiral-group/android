/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.api.rest.SessionControlsApi
import io.element.android.libraries.agentplatform.api.rest.VoiceSessionsApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeAgentSpacesApi
import io.element.android.libraries.agentplatform.test.rest.FakeSessionControlsApi
import io.element.android.libraries.agentplatform.test.rest.FakeVoiceSessionsApi
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentArtifact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterEffect
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRoomRead
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterUndoEnd
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentConversation
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentSessionTranslation
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.spiral.agentcenter.FakeSpiralAgentCenter
import io.element.android.libraries.matrix.test.spiral.agentcenter.aStep
import io.element.android.libraries.matrix.test.spiral.agentcenter.anAgentCenterSnapshot
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRoster
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentCenterTest {
    /** Its removal and its reads as Rust drives them; the switch's write replaced by the next, as a double tap does. */
    private val removal = AgentCenterEffect.Request(1, AgentCenterRequest.End("s"))
    private val read = AgentCenterEffect.Request(2, AgentCenterRequest.ReadControls("s"))
    private val write = AgentCenterEffect.Request(3, AgentCenterRequest.PutControl("s", "recording", "first"))
    private val removed = AgentCenterAction.Remove("s")

    @Test
    fun `an assistant removed right before leaving is still removed on the server`() = runTest {
        val sent = CompletableDeferred<Unit>()
        val server = CompletableDeferred<Unit>()
        var hasReachedServer = false
        val api = object : VoiceSessionsApi by FakeVoiceSessionsApi() {
            override suspend fun endOrPurgeRaw(sessionId: String, purge: Boolean?): AgentPlatformResult<ResponseBody?> {
                sent.complete(Unit)
                server.await()
                hasReachedServer = true
                return AgentPlatformResult.Success(null, 204)
            }
        }
        val call = FakeAgentCenterCall()
        val core = FakeSpiralAgentCenter {
            when (it.name) {
                "remove" -> aStep(removal)
                "stop" -> aStep(AgentCenterEffect.Ended(removed, isDone = false))
                else -> aStep()
            }
        }
        val center = createCenter(core, call, client = FakeAgentPlatformClient(voiceSessions = api))
        center.remove("s")
        center.stop()
        runCurrent()
        assertThat(sent.isCompleted).isTrue()
        assertThat(core.isClosed).isTrue()
        assertThat(call.ended).containsExactly(removed to false)
        server.complete(Unit)
        runCurrent()
        assertThat(hasReachedServer).isTrue()
        // Its answer finds the call over, and the closed core isn't touched (it would throw)
        assertThat(core.answers).isEmpty()
    }

    @Test
    fun `leaving cancels what Rust says, and lets an invite, a kick, a resume and an add finish`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val finished = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        suspend fun work(name: String) {
            try {
                gate.await()
                finished += name
            } finally {
                if (name !in finished) cancelled += name
            }
        }
        val sessions = object : VoiceSessionsApi by FakeVoiceSessionsApi() {
            override suspend fun attachRaw(id: String, body: RequestBody): AgentPlatformResult<ResponseBody?> {
                work("attach")
                return AgentPlatformResult.Success("{}".toResponseBody(), 202)
            }
        }
        val controls = object : SessionControlsApi by FakeSessionControlsApi() {
            override suspend fun getSessionControlsRaw(sessionId: String): AgentPlatformResult<ResponseBody?> {
                work("read")
                return AgentPlatformResult.Success("{}".toResponseBody())
            }

            override suspend fun putSessionControlRaw(sessionId: String, control: String, body: RequestBody): AgentPlatformResult<ResponseBody?> {
                work("write")
                return AgentPlatformResult.Success("{}".toResponseBody())
            }
        }
        val core = FakeSpiralAgentCenter {
            when (it.name) {
                "reload" -> aStep(
                    read,
                    write,
                    AgentCenterEffect.Request(4, AgentCenterRequest.Attach("a", "{}")),
                    AgentCenterEffect.Request(5, AgentCenterRequest.Resume("a")),
                    AgentCenterEffect.Invite(6, "@assistant-a:spiral.md"),
                    AgentCenterEffect.Kick(7, "@assistant-b:spiral.md"),
                    AgentCenterEffect.RefreshTranslationFacts(8),
                )
                "stop" -> aStep(AgentCenterEffect.Cancel(2), AgentCenterEffect.Cancel(3), AgentCenterEffect.Cancel(8))
                else -> aStep()
            }
        }
        val center = createCenter(
            core = core,
            call = FakeAgentCenterCall(refreshTranslationFactsLambda = {
                work("facts")
                true
            }),
            client = FakeAgentPlatformClient(voiceSessions = sessions, sessionControls = controls),
            room = FakeAgentCenterRoom(
                inviteLambda = {
                    work("invite")
                    true
                },
                kickLambda = {
                    work("kick")
                    AgentCenterAnswer.Kick(isOk = true)
                },
            ),
            resume = {
                work("resume")
                true
            },
        )
        center.reload()
        runCurrent()
        center.stop()
        runCurrent()
        assertThat(cancelled).containsExactly("read", "write", "facts")
        gate.complete(Unit)
        runCurrent()
        assertThat(finished).containsExactly("attach", "resume", "invite", "kick")
        // Of the call that is over only the add's answer is Rust's, which may name a session used again
        assertThat(core.answers).containsExactly(4L to AgentCenterAnswer.Http(202, "{}"))
        assertThat(core.isClosed).isTrue()
    }

    /** Where a removal never arrived an add takes the old session up again: the removal still owed would take the assistant away. */
    @Test
    fun `a session used again is told before what the step starts, and a late add's after the call too`() = runTest {
        val server = CompletableDeferred<Unit>()
        val api = object : VoiceSessionsApi by FakeVoiceSessionsApi() {
            override suspend fun attachRaw(id: String, body: RequestBody): AgentPlatformResult<ResponseBody?> {
                server.await()
                return AgentPlatformResult.Failure(AgentPlatformError.Http(409, body = "old"))
            }
        }
        val core = FakeSpiralAgentCenter {
            when (it.name) {
                "remove" -> aStep(removal, usedSessions = listOf("t"))
                "attach" -> aStep(AgentCenterEffect.Request(4, AgentCenterRequest.Attach("a", "{}")))
                "answer" -> if (it.arguments[0] == 4L) aStep(usedSessions = listOf("old")) else aStep()
                else -> aStep()
            }
        }
        val client = FakeAgentPlatformClient(voiceSessions = api)
        val owed = FakeOwedEnds(FakeAgentPlatformClient(voiceSessions = FakeVoiceSessionsApi(endOrPurgeRawResult = { _, _ ->
            AgentPlatformResult.Success(null, 204)
        })))
        val center = createCenter(core, client = client, owedEnds = owed)
        center.remove("s")
        center.attach("a", anAttach, job = null)
        runCurrent()
        assertThat(owed.asked).containsExactly("used t", "end s", "add").inOrder()
        center.stop()
        runCurrent()
        assertThat(core.isClosed).isFalse()
        // Nothing but that answer is heard after the call
        center.reload()
        center.look()
        runCurrent()
        assertThat(core.calls.last().name).isEqualTo("stop")
        server.complete(Unit)
        runCurrent()
        assertThat(owed.asked.last()).isEqualTo("used old")
        assertThat(core.isClosed).isTrue()
    }

    @Test
    fun `a removal answered at last has my assistants read again, while the call is on`() = runTest {
        val core = FakeSpiralAgentCenter()
        val owed = FakeOwedEnds()
        val center = createCenter(core, owedEnds = owed)
        runCurrent()
        owed.answers.emit(Unit)
        runCurrent()
        assertThat(core.calls.count { it.name == "reload" }).isEqualTo(1)
        center.stop()
        runCurrent()
        owed.answers.emit(Unit)
        runCurrent()
        assertThat(core.calls.last().name).isEqualTo("stop")
    }

    @Test
    fun `a double tap on a switch cancels the first write, sends the second and answers both`() = runTest {
        val sent = mutableListOf<String>()
        val controls = object : SessionControlsApi by FakeSessionControlsApi() {
            override suspend fun putSessionControlRaw(sessionId: String, control: String, body: RequestBody): AgentPlatformResult<ResponseBody?> {
                sent += body.text()
                if (sent.size == 1) awaitCancellation()
                return AgentPlatformResult.Success("written".toResponseBody())
            }
        }
        val switched = AgentCenterAction.Switch("s", VoiceSwitch.Recording)
        val call = FakeAgentCenterCall()
        val core = FakeSpiralAgentCenter {
            when {
                it.name == "setSwitch" && it.arguments[2] == true -> aStep(write)
                it.name == "setSwitch" -> aStep(AgentCenterEffect.Cancel(3))
                it.name == "answer" && it.arguments[0] == 3L -> aStep(
                    AgentCenterEffect.Ended(switched, isDone = false),
                    AgentCenterEffect.Request(4, AgentCenterRequest.PutControl("s", "recording", "second")),
                )
                it.name == "answer" && it.arguments[0] == 4L -> aStep(AgentCenterEffect.Ended(switched, isDone = true))
                else -> aStep()
            }
        }
        val center = createCenter(core, call, client = FakeAgentPlatformClient(sessionControls = controls))
        val first = AgentCenterAsk()
        center.setSwitch("s", VoiceSwitch.Recording, isEnabled = true, asked = first)
        val second = AgentCenterAsk()
        center.setSwitch("s", VoiceSwitch.Recording, isEnabled = false, asked = second)
        runCurrent()
        assertThat(core.calls.filter { it.name == "setSwitch" }.map { it.arguments[2] }).containsExactly(true, false).inOrder()
        assertThat(sent).containsExactly("first", "second").inOrder()
        assertThat(core.answers).containsExactly(
            3L to AgentCenterAnswer.Cancelled,
            4L to AgentCenterAnswer.Http(200, "written"),
        )
        assertThat(call.endedAsks).containsExactly(first to false, second to true).inOrder()
    }

    @Test
    fun `an answer that came before its cancel is the answer`() = runTest {
        val answered = CompletableDeferred<Unit>()
        val core = FakeSpiralAgentCenter {
            when (it.name) {
                "reload" -> aStep(AgentCenterEffect.ReadRoom(1))
                "look" -> aStep(AgentCenterEffect.Cancel(1))
                else -> aStep()
            }
        }
        val room = AgentCenterRoomRead(listOf("@ann:spiral.md"), canKick = true)
        val center = createCenter(
            core = core,
            room = FakeAgentCenterRoom(readLambda = {
                answered.complete(Unit)
                room
            }),
        )
        center.reload()
        // Queued behind the reload, ahead of the read's answer
        center.look()
        runCurrent()
        assertThat(core.calls.map { it.name }).containsExactly("snapshot", "reload", "look", "answer").inOrder()
        assertThat(core.answers).containsExactly(1L to AgentCenterAnswer.Room(room))
    }

    @Test
    fun `a sign-out in the middle of a request cancels it and closes the core, once`() = runTest {
        var isCancelled = false
        val controls = object : SessionControlsApi by FakeSessionControlsApi() {
            override suspend fun getSessionControlsRaw(sessionId: String): AgentPlatformResult<ResponseBody?> = try {
                awaitCancellation()
            } finally {
                isCancelled = true
            }
        }
        val core = FakeSpiralAgentCenter { if (it.name == "reload") aStep(read, nextLookAtMs = 5_000) else aStep() }
        val session = sessionScope()
        val center = createCenter(core, client = FakeAgentPlatformClient(sessionControls = controls), sessionScope = session)
        center.reload()
        runCurrent()
        session.cancel()
        runCurrent()
        assertThat(isCancelled).isTrue()
        assertThat(core.isClosed).isTrue()
        assertThat(core.calls.count { it.name == "stop" }).isEqualTo(1)
        // The call hears of the sign-out later, and stops too
        center.stop()
        center.reload()
        advanceTimeBy(10_000)
        assertThat(core.calls.count { it.name == "stop" }).isEqualTo(1)
    }

    @Test
    fun `a session that ended before the call is made leaves a closed core`() = runTest {
        val session = sessionScope().apply { cancel() }
        val core = FakeSpiralAgentCenter()
        val center = createCenter(core, sessionScope = session)
        center.reload()
        runCurrent()
        assertThat(core.isClosed).isTrue()
        assertThat(core.calls.map { it.name }).doesNotContain("reload")
    }

    @Test
    fun `after the end taps and questions are dropped`() = runTest {
        val core = FakeSpiralAgentCenter()
        val center = createCenter(core)
        assertThat(center.stage(FakeSpiralCallRoster(), emptyList(), null)).isNotNull()
        center.stop()
        center.setSwitch("s", VoiceSwitch.Summary, isEnabled = true)
        center.pocketPairChanged("s", listOf("uk", "en"))
        center.stop()
        runCurrent()
        assertThat(core.calls.map { it.name }).containsExactly("snapshot", "stage", "stop").inOrder()
        assertThat(center.stage(FakeSpiralCallRoster(), emptyList(), null)).isNull()
        assertThat(center.overrides("@assistant-a:spiral.md")).isNull()
        assertThat(center.switchWriteOut("s", VoiceSwitch.Summary)).isNull()
        assertThat(center.translationBlock(FakeSpiralCallRoster(), emptyList(), null, null)).isNull()
        assertThat(core.calls).hasSize(3)
    }

    @Test
    fun `the snapshot changes only when a step carries one`() = runTest {
        val loading = anAgentCenterSnapshot(isLoading = true)
        val core = FakeSpiralAgentCenter { if (it.name == "reload") aStep(snapshot = loading) else aStep() }
        val center = createCenter(core)
        assertThat(center.snapshot.value).isEqualTo(anAgentCenterSnapshot())
        center.reload()
        center.clearError()
        runCurrent()
        assertThat(center.snapshot.value).isEqualTo(loading)
    }

    @Test
    fun `the timer is the last step's, on the call's clock, and a time past is looked at now`() = runTest {
        val looks = mutableListOf<Long>()
        val next = ArrayDeque<AgentCenterStep>()
        val core = FakeSpiralAgentCenter {
            if (it.name == "look") looks += checkNotNull(it.nowMs)
            next.removeFirstOrNull() ?: aStep()
        }
        val center = createCenter(core)
        next += aStep(nextLookAtMs = currentTime + 5_000)
        center.reload()
        runCurrent()
        // Replaced by a later one, then by none
        next += aStep(nextLookAtMs = currentTime + 8_000)
        center.reload()
        advanceTimeBy(7_999)
        assertThat(looks).isEmpty()
        next += aStep()
        advanceTimeBy(2)
        assertThat(looks).containsExactly(8_000L)
        next += aStep(nextLookAtMs = currentTime + 1_000)
        next += aStep(nextLookAtMs = null)
        center.reload()
        center.reload()
        advanceTimeBy(5_000)
        assertThat(looks).hasSize(1)
        next += aStep(nextLookAtMs = currentTime - 3_000)
        center.reload()
        runCurrent()
        assertThat(looks).hasSize(2)
        // And none once the call is over
        next += aStep(nextLookAtMs = currentTime + 1_000)
        center.reload()
        center.stop()
        advanceTimeBy(5_000)
        assertThat(looks).hasSize(2)
    }

    @Test
    fun `the call is told in the step's order, and what it asks in turn waits for the step to end`() = runTest {
        lateinit var center: AgentCenter
        val call = FakeAgentCenterCall(onToggleJob = { center.attach("a", anAttach, it) })
        val core = FakeSpiralAgentCenter {
            when (it.name) {
                "tryAgain" -> aStep(
                    AgentCenterEffect.ToggleJob(AssistantJob.Summary),
                    AgentCenterEffect.MoveTranslationToMyLanguage("s", "uk"),
                )
                else -> aStep()
            }
        }
        center = createCenter(core, call)
        center.tryAgain(AssistantJob.Summary, aTryAgain)
        runCurrent()
        assertThat(call.toggles).containsExactly(AssistantJob.Summary)
        assertThat(call.moves).containsExactly("s" to "uk")
        assertThat(core.calls.map { it.name }).containsExactly("snapshot", "tryAgain", "attach").inOrder()
    }

    @Test
    fun `an invite, a kick and the facts are answered with what came of them`() = runTest {
        val core = FakeSpiralAgentCenter {
            if (it.name == "reload") {
                aStep(AgentCenterEffect.Invite(1, "@a:x"), AgentCenterEffect.Kick(2, "@b:x"), AgentCenterEffect.RefreshTranslationFacts(3))
            } else {
                aStep()
            }
        }
        val center = createCenter(
            core = core,
            call = FakeAgentCenterCall(refreshTranslationFactsLambda = { false }),
            room = FakeAgentCenterRoom(
                inviteLambda = { it == "@a:x" },
                kickLambda = { AgentCenterAnswer.Kick(isOk = it != "@b:x", membership = RoomMembershipState.LEAVE) },
            ),
        )
        center.reload()
        runCurrent()
        assertThat(core.answers).containsExactly(
            1L to AgentCenterAnswer.Done(true),
            2L to AgentCenterAnswer.Kick(isOk = false, membership = RoomMembershipState.LEAVE),
            3L to AgentCenterAnswer.Done(false),
        ).inOrder()
    }

    @Test
    fun `an ask refused at once ends as itself, while an earlier one of the same action still waits`() = runTest {
        val attach = AgentCenterAction.Attach("a")
        val server = CompletableDeferred<Unit>()
        val api = object : VoiceSessionsApi by FakeVoiceSessionsApi() {
            override suspend fun attachRaw(id: String, body: RequestBody): AgentPlatformResult<ResponseBody?> {
                server.await()
                return AgentPlatformResult.Success("{}".toResponseBody(), 202)
            }
        }
        val core = FakeSpiralAgentCenter {
            when {
                it.name == "attach" && it.arguments[2] == AssistantJob.Recording ->
                    aStep(AgentCenterEffect.Request(1, AgentCenterRequest.Attach("a", "{}")))
                it.name == "attach" -> aStep(AgentCenterEffect.Ended(attach, isDone = false))
                it.name == "answer" -> aStep(AgentCenterEffect.Ended(attach, isDone = true))
                else -> aStep()
            }
        }
        val call = FakeAgentCenterCall()
        val center = createCenter(core, call, client = FakeAgentPlatformClient(voiceSessions = api))
        val recording = AgentCenterAsk()
        center.attach("a", anAttach, AssistantJob.Recording, asked = recording)
        val translation = AgentCenterAsk()
        center.attach("a", anAttach, AssistantJob.Translation, asked = translation)
        runCurrent()
        assertThat(call.endedAsks).containsExactly(translation to false)
        server.complete(Unit)
        runCurrent()
        assertThat(call.endedAsks).containsExactly(translation to false, recording to true).inOrder()
    }

    @Test
    fun `leaving ends every ask that still runs, each once`() = runTest {
        val core = FakeSpiralAgentCenter {
            if (it.name == "stop") {
                aStep(AgentCenterEffect.Ended(removed, isDone = false), AgentCenterEffect.Ended(AgentCenterAction.Reload, isDone = false))
            } else {
                aStep()
            }
        }
        val call = FakeAgentCenterCall()
        val center = createCenter(core, call)
        val remove = AgentCenterAsk()
        center.remove("s", asked = remove)
        val reload = AgentCenterAsk()
        center.reload(asked = reload)
        center.stop()
        // Too late to end
        center.reload()
        runCurrent()
        assertThat(call.endedAsks).containsExactly(remove to false, reload to false)
    }

    @Test
    fun `work that throws is answered as failed, whatever it is, and the call goes on`() = runTest {
        fun broken(): Nothing = error("broken: @assistant-a:spiral.md")
        val server = CompletableDeferred<Unit>()
        val sessions = object : VoiceSessionsApi by FakeVoiceSessionsApi(fetchSessionRawResult = { broken() }) {
            override suspend fun endOrPurgeRaw(sessionId: String, purge: Boolean?): AgentPlatformResult<ResponseBody?> {
                server.await()
                return AgentPlatformResult.Success(null, 204)
            }
        }
        val core = FakeSpiralAgentCenter {
            if (it.name == "reload") {
                aStep(
                    removal,
                    AgentCenterEffect.Request(2, AgentCenterRequest.ReadProgress("s")),
                    AgentCenterEffect.Request(3, AgentCenterRequest.ListOwnAgents),
                    AgentCenterEffect.Request(4, AgentCenterRequest.ReadCatalog),
                    AgentCenterEffect.Request(5, AgentCenterRequest.Resume("a")),
                    AgentCenterEffect.Invite(6, "@a:x"),
                    AgentCenterEffect.Kick(7, "@b:x"),
                    AgentCenterEffect.ReadRoom(8),
                    AgentCenterEffect.RefreshTranslationFacts(9),
                )
            } else {
                aStep()
            }
        }
        val center = createCenter(
            core = core,
            call = FakeAgentCenterCall(refreshTranslationFactsLambda = { broken() }),
            client = FakeAgentPlatformClient(
                voiceSessions = sessions,
                agentSpaces = FakeAgentSpacesApi(listMyAgentSpacesResult = { broken() }),
            ),
            room = FakeAgentCenterRoom(readLambda = { broken() }, inviteLambda = { broken() }, kickLambda = { broken() }),
            readCatalog = { broken() },
            resume = { broken() },
        )
        center.reload()
        advanceTimeBy(100)
        assertThat(core.answers).containsExactly(
            2L to AgentCenterAnswer.Http(0, ""),
            3L to AgentCenterAnswer.OwnAgents(null),
            4L to AgentCenterAnswer.Catalog(null),
            5L to AgentCenterAnswer.Resumed(false),
            6L to AgentCenterAnswer.Done(false),
            7L to AgentCenterAnswer.Kick(isOk = false),
            8L to AgentCenterAnswer.Room(null),
            9L to AgentCenterAnswer.Done(false),
        )
        center.look()
        server.complete(Unit)
        runCurrent()
        assertThat(core.calls.map { it.name }).contains("look")
        assertThat(core.answers).contains(1L to AgentCenterAnswer.Http(204, ""))
    }

    @Test
    fun `a write waits out the 503 only until its assistant comes into the call`() = runTest {
        val sentAt = mutableListOf<Long>()
        val controls = object : SessionControlsApi by FakeSessionControlsApi() {
            override suspend fun putSessionControlRaw(sessionId: String, control: String, body: RequestBody): AgentPlatformResult<ResponseBody?> {
                sentAt += currentTime
                return AgentPlatformResult.Failure(AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable")))
            }
        }
        val core = FakeSpiralAgentCenter {
            when (it.name) {
                "reload" -> aStep(snapshot = anAgentCenterSnapshot().copy(sessions = listOf(aSession("s", AGENT))))
                "setSwitch" -> aStep(write)
                else -> aStep()
            }
        }
        val center = createCenter(core, client = FakeAgentPlatformClient(sessionControls = controls))
        center.reload()
        center.settle(FakeSpiralCallRoster(agents = listOf("@assistant-other:spiral.md")))
        center.setSwitch("s", VoiceSwitch.Recording, isEnabled = true)
        advanceTimeBy(1_000)
        center.settle(FakeSpiralCallRoster(agents = listOf("@assistant-other:spiral.md", AGENT)))
        advanceTimeBy(20_000)
        // Half a second after it came, once; then the waits as they are, and Rust hears the last answer
        assertThat(sentAt).containsExactly(0L, 1_500L, 4_500L, 9_500L).inOrder()
        assertThat(core.answers).containsExactly(3L to AgentCenterAnswer.Http(503, ""))

        // One there all along ends no wait
        sentAt.clear()
        val start = currentTime
        center.setSwitch("s", VoiceSwitch.Recording, isEnabled = true)
        advanceTimeBy(20_000)
        assertThat(sentAt.map { it - start }).containsExactly(0L, 2_000L, 5_000L, 10_000L).inOrder()
    }

    @Test
    fun `an Undo failed by Rust's word alone, whatever error stands`() = runTest {
        val undo = AgentCenterAction.UndoChatTranslation(AGENT)
        val ends = ArrayDeque(listOf(AgentCenterUndoEnd.Replaced, AgentCenterUndoEnd.Done, AgentCenterUndoEnd.Failed))
        val older = anAgentCenterSnapshot().copy(lastError = AgentCenterError.Unavailable)
        val core = FakeSpiralAgentCenter {
            if (it.name == "undoChatTranslation") {
                val end = ends.removeFirst()
                aStep(AgentCenterEffect.Ended(undo, isDone = end == AgentCenterUndoEnd.Done), snapshot = older, undoEnds = listOf(end))
            } else {
                aStep()
            }
        }
        val call = FakeAgentCenterCall()
        val center = createCenter(core, call)
        val failed = List(3) {
            center.undoChatTranslation(AGENT)
            runCurrent()
            call.failedUndos
        }
        assertThat(failed).containsExactly(0, 0, 1).inOrder()
        assertThat(call.ended).containsExactly(undo to false, undo to true, undo to false).inOrder()
    }

    private fun TestScope.sessionScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private fun TestScope.createCenter(
        core: FakeSpiralAgentCenter,
        call: AgentCenterCall = FakeAgentCenterCall(),
        client: AgentPlatformClient = FakeAgentPlatformClient(),
        room: AgentCenterRoom = FakeAgentCenterRoom(),
        readCatalog: suspend () -> List<VoiceLanguage>? = { null },
        resume: suspend (String) -> Boolean = { true },
        sessionScope: CoroutineScope = sessionScope(),
        owedEnds: OwedEnds = FakeOwedEnds(client),
    ): AgentCenter = DefaultAgentCenter(
        core = core,
        requests = AgentCenterRequests(client, A_ROOM_ID, readCatalog = readCatalog, resume = resume, ownAgents = FakeOwnAgents(), owedEnds = owedEnds),
        owedEnds = owedEnds,
        room = room,
        call = call,
        sessionScope = sessionScope,
        serial = StandardTestDispatcher(testScheduler),
        clock = CallClock { currentTime },
    )
}

private const val AGENT = "@assistant-a:spiral.md"

private val aControl = AgentArtifact(isEnabled = false, isStopped = false, revision = 0, delivery = AgentDelivery.NotArmed)

private fun aSession(id: String, agentUserId: String) = AgentCenterSession(
    sessionId = id,
    agentUserId = agentUserId,
    isEnding = false,
    isControlsRead = true,
    recording = aControl,
    summary = aControl,
    translation = AgentSessionTranslation(
        revision = 0,
        source = null,
        style = null,
        forLanguage = null,
        pocket = null,
        lanes = emptyList(),
        isOn = false,
        isStandby = false,
        isSyncing = false,
        stoppedReason = null,
        pause = null,
        languages = emptyList(),
    ),
    conversation = AgentConversation(isAvailable = false, revision = 0),
)

private val anAttach = AgentCenterAttach(translation = null, isRecording = false, isSummary = true, isConversation = false)

private val aTryAgain = TryAgainFacts(
    isTranslationOn = false,
    isSummaryOn = false,
    isRecordingOn = false,
    isTalking = false,
    ownLanguage = null,
    myLanguage = "uk",
)
