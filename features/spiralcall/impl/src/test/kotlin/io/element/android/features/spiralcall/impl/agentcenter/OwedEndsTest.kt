/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeVoiceSessionsApi
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndTry
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsClock
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsSending
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStore
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralOwedEnds
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.agentcenter.FakeSpiralAgentCenters
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OwedEndsTest {
    /** What happened, in order: Rust's calls, the disk's writes and the sendings. */
    private val events = mutableListOf<String>()

    /** Rust as a script: what each call, by its name, answers; the first of those left. */
    private val script = mutableMapOf<String, ArrayDeque<OwedEndsStep>>()

    /** What the server says, by turns; none left is a 204. */
    private val server = ArrayDeque<suspend () -> EndAnswer>()
    private var isDiskFull = false

    /** When Rust looks next, as the job is told it; among the events too where a test asks for their order. */
    private val works = mutableListOf<Long?>()
    private var isWorkTold = false
    private val isOnline = MutableStateFlow(true)
    private val isInForeground = MutableStateFlow(true)

    @Test
    fun `at the account's start what is stored is read and looked at, and what is due is sent`() = runTest {
        script("look", aStep(store = OwedEndsStore.Write("aged"), sends = listOf(OwedEndTry("s", 1))))
        script("answered", aStep(store = OwedEndsStore.Remove))
        owedEnds()
        runCurrent()
        assertThat(events).containsExactly("made of kept", "look", "stored aged", "sent s", "answered s 1 204 null", "stored null").inOrder()
    }

    /** An app that dies while the removal is out still owes it. */
    @Test
    fun `a tap's removal is stored before it is sent, and its answer is Rust's and the call's`() = runTest {
        val ends = owedEnds()
        script("sending", aStep(store = OwedEndsStore.Write("owed")))
        server += { EndAnswer(503, "wait", retryAfter = "7") }
        assertThat(ends.end("s")).isEqualTo(AgentCenterAnswer.Http(503, "wait"))
        runCurrent()
        assertThat(events.drop(2)).containsExactly("sending s", "stored owed", "sent s", "answered s 9 503 7").inOrder()
    }

    /** Android may end the process at any moment after the tap: the job is there before the removal is on its way. */
    @Test
    fun `the job is set after the text and before the sending, and told when nothing is owed`() = runTest {
        isWorkTold = true
        val ends = owedEnds()
        runCurrent()
        assertThat(works).containsExactly(null)
        script("sending", aStep(store = OwedEndsStore.Write("owed"), nextLookAtMs = 120_000))
        script("answered", aStep(store = OwedEndsStore.Remove))
        ends.end("s")
        runCurrent()
        assertThat(events.drop(3)).containsExactly(
            "sending s",
            "stored owed",
            "work 120000",
            "sent s",
            "answered s 9 204 null",
            "stored null",
            "work null",
        ).inOrder()
    }

    @Test
    fun `a job's look returns once what it sent is answered`() = runTest {
        val ends = owedEnds()
        runCurrent()
        val answer = CompletableDeferred<Unit>()
        server += {
            answer.await()
            EndAnswer(204)
        }
        script("look", aStep(sends = listOf(OwedEndTry("s", 1)), nextLookAtMs = 120_000))
        val look = async { ends.look() }
        runCurrent()
        assertThat(events.last()).isEqualTo("sent s")
        assertThat(look.isCompleted).isFalse()
        answer.complete(Unit)
        runCurrent()
        assertThat(look.isCompleted).isTrue()
        assertThat(works.last()).isNull()
    }

    @Test
    fun `it is sent again when Rust says, also after its call, until it is answered`() = runTest {
        val ends = owedEnds()
        val heard = mutableListOf<Unit>()
        backgroundScope.launch { ends.answers.collect { heard += it } }
        // The look at the start isn't the script's
        runCurrent()
        script("answered", aStep(nextLookAtMs = 5_000), aStep(nextLookAtMs = 20_000), aStep())
        script("look", aStep(sends = listOf(OwedEndTry("s", 10))), aStep(sends = listOf(OwedEndTry("s", 11))))
        server += { EndAnswer(0) }
        server += { EndAnswer(0) }
        ends.end("s")
        advanceTimeBy(4_999)
        assertThat(events.count { it == "sent s" }).isEqualTo(1)
        advanceTimeBy(2)
        runCurrent()
        assertThat(events.count { it == "sent s" }).isEqualTo(2)
        // Nobody answered, so nothing is worth a new read
        assertThat(heard).isEmpty()
        advanceTimeBy(15_000)
        runCurrent()
        assertThat(events.last()).isEqualTo("answered s 11 204 null")
        assertThat(heard).hasSize(1)
        advanceTimeBy(3_600_000)
        assertThat(events.count { it == "sent s" }).isEqualTo(3)
    }

    @Test
    fun `a network that comes back wakes it, and coming to the front looks, but not being there at the start`() = runTest {
        owedEnds()
        runCurrent()
        assertThat(events).containsExactly("made of kept", "look").inOrder()
        isOnline.value = false
        isInForeground.value = false
        runCurrent()
        assertThat(events).hasSize(2)
        isOnline.value = true
        runCurrent()
        isInForeground.value = true
        runCurrent()
        assertThat(events.drop(2)).containsExactly("wake", "look").inOrder()
    }

    @Test
    fun `a disk that refuses holds no removal back, and gets the newest text once it takes it`() = runTest {
        val ends = owedEnds()
        isDiskFull = true
        script("sending", aStep(store = OwedEndsStore.Write("one")))
        script("usedAgain", aStep(store = OwedEndsStore.Write("two")))
        ends.end("s")
        ends.usedAgain("t")
        runCurrent()
        assertThat(events).contains("sent s")
        isDiskFull = false
        isInForeground.value = false
        runCurrent()
        isInForeground.value = true
        runCurrent()
        assertThat(events.filter { it.startsWith("stored") }).containsExactly("stored two")
        // Written once
        ends.usedAgain("u")
        runCurrent()
        assertThat(events.filter { it.startsWith("stored") }).hasSize(1)
    }

    @Test
    fun `an add waits until no removal is on its way, the tap's own and those sent again`() = runTest {
        val ends = owedEnds()
        val (own, again) = CompletableDeferred<Unit>() to CompletableDeferred<Unit>()
        server += {
            own.await()
            EndAnswer(204)
        }
        server += {
            again.await()
            EndAnswer(204)
        }
        launch { ends.end("s") }
        runCurrent()
        script("wake", aStep(sends = listOf(OwedEndTry("t", 3))))
        val add = async { ends.add { NO_CONTENT } }
        runCurrent()
        assertThat(events.last()).isEqualTo("sent t")
        own.complete(Unit)
        runCurrent()
        assertThat(add.isCompleted).isFalse()
        again.complete(Unit)
        runCurrent()
        assertThat(add.isCompleted).isTrue()
        // With none owed it goes at once
        assertThat(ends.add { NO_CONTENT }).isEqualTo(NO_CONTENT)
    }

    @Test
    fun `none goes again while an add is out, from right before its request until Rust has its answer as it came`() = runTest {
        val ends = owedEnds()
        runCurrent()
        val answer = CompletableDeferred<AgentCenterAnswer.Http>()
        val add = async {
            ends.add {
                events += "add sent"
                answer.await()
            }
        }
        runCurrent()
        assertThat(events.drop(2)).containsExactly("wake", "adding", "add sent").inOrder()
        // What Rust sends again then waits for nobody
        script("added", aStep(store = OwedEndsStore.Remove, sends = listOf(OwedEndTry("t", 3))))
        answer.complete(AgentCenterAnswer.Http(409, "the old session"))
        runCurrent()
        assertThat(add.await()).isEqualTo(AgentCenterAnswer.Http(409, "the old session"))
        assertThat(events.drop(5)).containsExactly("added 409 the old session", "stored null", "sent t", "answered t 3 204 null").inOrder()
    }

    @Test
    fun `an add waits for a removal that went just before it was told of`() = runTest {
        val ends = owedEnds()
        runCurrent()
        val again = CompletableDeferred<Unit>()
        server += {
            again.await()
            EndAnswer(204)
        }
        script("adding", aStep(sends = listOf(OwedEndTry("t", 3))))
        val add = async { ends.add { NO_CONTENT.also { events += "add sent" } } }
        runCurrent()
        assertThat(events.last()).isEqualTo("sent t")
        again.complete(Unit)
        add.await()
        runCurrent()
        assertThat(events.takeLast(3)).containsExactly("answered t 3 204 null", "add sent", "added 204 ").inOrder()
    }

    @Test
    fun `an add that broke or was cancelled is over too, without an answer, and one that never began is nothing`() = runTest {
        val ends = owedEnds()
        runCurrent()
        assertThat(runCatchingExceptions { ends.add { error("broken") } }.isFailure).isTrue()
        runCurrent()
        assertThat(events.drop(2)).containsExactly("wake", "adding", "added 0 ").inOrder()

        val add = launch { ends.add { awaitCancellation() } }
        runCurrent()
        add.cancel()
        runCurrent()
        assertThat(events.drop(5)).containsExactly("wake", "adding", "added 0 ").inOrder()

        val removal = CompletableDeferred<Unit>()
        server += {
            removal.await()
            EndAnswer(204)
        }
        script("wake", aStep(sends = listOf(OwedEndTry("t", 3))))
        val waiting = launch { ends.add { NO_CONTENT } }
        runCurrent()
        waiting.cancel()
        removal.complete(Unit)
        runCurrent()
        assertThat(events.drop(8)).containsExactly("wake", "sent t", "answered t 3 204 null").inOrder()
    }

    @Test
    fun `a sending that broke is one without an answer, and no add waits for it`() = runTest {
        val ends = owedEnds()
        server += { error("broken") }
        assertThat(ends.end("s")).isEqualTo(AgentCenterAnswer.Http(0, ""))
        ends.add { NO_CONTENT }
        assertThat(events).contains("answered s 9 0 null")
    }

    @Test
    fun `a sign-out ends it all, and what is asked afterwards is nothing`() = runTest {
        val session = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val ends = owedEnds(session)
        script("answered", aStep(nextLookAtMs = 5_000))
        server += { EndAnswer(0) }
        ends.end("s")
        runCurrent()
        session.cancel()
        runCurrent()
        assertThat(events.last()).isEqualTo("closed")
        ends.usedAgain("s")
        isOnline.value = false
        isOnline.value = true
        advanceTimeBy(3_600_000)
        assertThat(events.last()).isEqualTo("closed")
    }

    @Test
    fun `an account's text is its own, and goes with it`() = runTest {
        val texts = DataStoreOwedEnds(FakePreferenceDataStoreFactory())
        val (mine, theirs) = texts.of(ME) to texts.of(OTHER)
        assertThat(mine.read()).isNull()
        assertThat(mine.write("mine")).isTrue()
        assertThat(theirs.write("theirs")).isTrue()
        assertThat(texts.of(ME).read()).isEqualTo("mine")
        texts.onSessionRemoved(ME.value)
        assertThat(mine.read()).isNull()
        assertThat(theirs.read()).isEqualTo("theirs")
        theirs.write(null)
        assertThat(theirs.read()).isNull()
    }

    @Test
    fun `an open account has one, of its own platform and text, and an account opened again another`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CoroutineScope(SupervisorJob() + dispatcher)
        val client = FakeMatrixClient(sessionCoroutineScope = session)
        val texts = DataStoreOwedEnds(FakePreferenceDataStoreFactory())
        texts.of(A_SESSION_ID).write("kept")
        val network = FakeNetworkMonitor(NetworkStatus.Disconnected)
        val ended = mutableListOf<String>()
        val accounts = DefaultAccountsOwedEnds(
            centers = FakeSpiralAgentCenters(owedEnds = { stored, clock ->
                assertThat(clock).isEqualTo(OwedEndsClock(currentTime, 1_800_000_000_000))
                ScriptedOwedEnds("$stored")
            }),
            texts = texts,
            platformClientFactory = {
                assertThat(it).isSameInstanceAs(client)
                FakeAgentPlatformClient(
                    voiceSessions = FakeVoiceSessionsApi(endOrPurgeRawResult = { id, _ ->
                        ended += id
                        AgentPlatformResult.Success(null, 204)
                    })
                )
            },
            networkMonitor = network,
            foreground = FakeAppForegroundStateService(),
            dispatchers = CoroutineDispatchers(io = dispatcher, computation = dispatcher, main = dispatcher),
            clock = CallClock { currentTime },
            wallClock = FakeSystemClock(epochMillisResult = 1_800_000_000_000),
            work = FakeOwedEndsWork(),
        )
        // Opened by a push, with no screen
        accounts.onClientOpened(client)
        // DataStore reads on threads of its own
        repeat(500) {
            runCurrent()
            if (events.size < 2) Thread.sleep(10)
        }
        assertThat(events).containsExactly("made of kept", "look").inOrder()
        val ends = accounts.of(client)
        assertThat(accounts.of(client)).isSameInstanceAs(ends)
        assertThat(ends.end("s")).isEqualTo(AgentCenterAnswer.Http(204, ""))
        assertThat(ended).containsExactly("s")
        network.connectivity.value = NetworkStatus.Connected
        runCurrent()
        assertThat(events).contains("wake")
        session.cancel()
        runCurrent()
        assertThat(accounts.of(client)).isNotSameInstanceAs(ends)
    }

    private fun script(call: String, vararg steps: OwedEndsStep) {
        script.getOrPut(call) { ArrayDeque() } += steps
    }

    private fun aStep(store: OwedEndsStore? = null, sends: List<OwedEndTry> = emptyList(), nextLookAtMs: Long? = null) =
        OwedEndsStep(store, sends, nextLookAtMs)

    private fun TestScope.owedEnds(scope: CoroutineScope = backgroundScope): OwedEnds = DefaultOwedEnds(
        createCore = { stored, _ -> ScriptedOwedEnds("$stored") },
        text = object : OwedEndsText {
            override suspend fun read() = "kept"

            override suspend fun write(text: String?): Boolean {
                if (!isDiskFull) events += "stored $text"
                return !isDiskFull
            }
        },
        send = {
            events += "sent $it"
            server.removeFirstOrNull()?.invoke() ?: EndAnswer(204)
        },
        setWork = {
            works += it
            if (isWorkTold) events += "work $it"
        },
        scope = scope,
        dispatcher = StandardTestDispatcher(testScheduler),
        clock = CallClock { currentTime },
        wallClock = FakeSystemClock(),
        isOnline = isOnline,
        isInForeground = isInForeground,
    )

    private inner class ScriptedOwedEnds(stored: String) : SpiralOwedEnds {
        private var isClosed = false

        init {
            events += "made of $stored"
        }

        private fun said(name: String, what: String = name): OwedEndsStep {
            check(!isClosed)
            events += what
            return script[name]?.removeFirstOrNull() ?: aStep()
        }

        override fun sending(sessionId: String, clock: OwedEndsClock) =
            OwedEndsSending(OwedEndTry(sessionId, 9), said("sending", "sending $sessionId"))

        override fun answered(endTry: OwedEndTry, status: Int, retryAfter: String?, clock: OwedEndsClock) =
            said("answered", "answered ${endTry.sessionId} ${endTry.tryId} $status $retryAfter")

        override fun usedAgain(sessionId: String, clock: OwedEndsClock) = said("usedAgain", "used $sessionId")

        override fun wake(clock: OwedEndsClock) = said("wake")

        override fun adding(clock: OwedEndsClock) = said("adding")

        override fun added(status: Int, body: String, clock: OwedEndsClock) = said("added", "added $status $body")

        override fun look(clock: OwedEndsClock) = said("look")

        override fun close() {
            isClosed = true
            events += "closed"
        }
    }

    private companion object {
        val NO_CONTENT = AgentCenterAnswer.Http(204, "")
        val ME = SessionId("@me:spiral.test")

        // Its id begins as the other's
        val OTHER = SessionId("@me:spiral.test2")
    }
}
