/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import io.element.android.libraries.platformsync.api.SessionStartHook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val HANDOVER = 10.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SpiralSessionEnterpriseServiceTest {
    private val calls = mutableListOf<String>()
    private val task = SpiralSessionTask {
        calls += "task"
        try {
            awaitCancellation()
        } finally {
            calls += "task ended"
        }
    }
    private val hook = object : SessionStartHook {
        override fun onSessionStarted() {
            calls += "started"
        }

        override fun onSessionEnded() {
            calls += "ended"
        }
    }
    private val screensMemory = SessionScreensMemory()
    private var language = "en"
    private val client = FakeMatrixClient(sessionCoroutineScope = CoroutineScope(SupervisorJob()))
    private val service = aService()

    /** A session graph's service over [client]: its hooks are the client's, made once ([hook]), unless given others. */
    private fun aService(
        startHooks: Set<SessionStartHook> = setOf(hook),
        tasks: Set<SpiralSessionTask> = setOf(task),
        client: FakeMatrixClient = this.client,
    ) = SpiralSessionEnterpriseService(
        startHooks = startHooks,
        tasks = tasks,
        matrixClient = client,
        screensMemory = screensMemory,
        handover = HANDOVER,
        language = { language },
    )

    @Test
    fun `calls are available, Spiral's own, through upstream's entry point (K3-6)`() = runTest {
        assertThat(service.isElementCallAvailable()).isTrue()
    }

    @Test
    fun `the hooks start with the session's node and end a hand-over after it`() = runTest {
        val service = aService(client = aClient())
        val node = nodeScope()
        val init = node.launch { service.init() }
        runCurrent()
        assertThat(calls).containsExactly("started", "task").inOrder()
        // It does not hold up what upstream does after it.
        assertThat(init.children.toList()).hasSize(1)

        node.cancel()
        runCurrent()
        assertThat(calls).containsExactly("started", "task", "task ended").inOrder()
        advanceTimeBy(HANDOVER - 1.milliseconds)
        assertThat(calls).doesNotContain("ended")
        advanceTimeBy(2.milliseconds)
        assertThat(calls).containsExactly("started", "task", "task ended", "ended").inOrder()
    }

    // Hardening 6b: an activity made anew (a font size) made a new session graph, whose service ended and started the hooks,
    // so the platform sync reconnected and the Agents tab and the feed read everything again
    @Test
    fun `a graph made anew over the same client in the same language hands the hooks over, without an end or a start`() = runTest {
        val client = aClient()
        val old = nodeScope()
        old.launch { aService(client = client).init() }
        runCurrent()
        old.cancel()
        runCurrent()
        val new = nodeScope()
        new.launch { aService(client = client).init() }
        advanceTimeBy(HANDOVER * 2)
        assertThat(calls.filter { it == "started" || it == "ended" }).containsExactly("started")

        new.cancel()
        advanceTimeBy(HANDOVER * 2)
        assertThat(calls.filter { it == "started" || it == "ended" }).containsExactly("started", "ended").inOrder()
    }

    @Test
    fun `a graph made anew in another language ends the hooks and starts them again, so what they read is read in it`() = runTest {
        val client = aClient()
        val old = nodeScope()
        old.launch { aService(client = client).init() }
        runCurrent()
        old.cancel()
        runCurrent()
        language = "uk"
        nodeScope().launch { aService(client = client).init() }
        runCurrent()
        assertThat(calls.filter { it == "started" || it == "ended" }).containsExactly("started", "ended", "started").inOrder()
        // The old graph's hand-over has nothing left to end
        advanceTimeBy(HANDOVER * 2)
        assertThat(calls.filter { it == "started" || it == "ended" }).containsExactly("started", "ended", "started").inOrder()
    }

    @Test
    fun `a graph whose hooks are its own ends what ran and starts them`() = runTest {
        val client = aClient()
        val old = nodeScope()
        old.launch { aService(client = client).init() }
        runCurrent()
        old.cancel()
        runCurrent()
        val own = object : SessionStartHook {
            override fun onSessionStarted() {
                calls += "own started"
            }

            override fun onSessionEnded() = Unit
        }
        nodeScope().launch { aService(startHooks = setOf(hook, own), client = client).init() }
        runCurrent()
        assertThat(calls.filter { "started" in it || it == "ended" }).containsExactly("started", "ended", "started", "own started").inOrder()
    }

    @Test
    fun `the client's end during the hand-over, a sign-out, ends the hooks at once`() = runTest {
        val clientScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val node = nodeScope()
        node.launch { aService(client = FakeMatrixClient(sessionCoroutineScope = clientScope)).init() }
        runCurrent()
        node.cancel()
        runCurrent()
        clientScope.cancel()
        runCurrent()
        assertThat(calls).contains("ended")
    }

    // The ordinary sign-out order: the client's scope is cancelled first, its screens go after
    @Test
    fun `a client whose scope ended before its screens went, a sign-out, still ends the hooks`() = runTest {
        val clientScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val node = nodeScope()
        node.launch { aService(client = FakeMatrixClient(sessionCoroutineScope = clientScope)).init() }
        runCurrent()
        clientScope.cancel()
        runCurrent()
        node.cancel()
        runCurrent()
        assertThat(calls).contains("ended")
    }

    @Test
    fun `another client's screens are its own`() = runTest {
        val first = nodeScope()
        first.launch { aService(client = aClient()).init() }
        runCurrent()
        first.cancel()
        runCurrent()
        nodeScope().launch { aService(client = aClient()).init() }
        advanceTimeBy(HANDOVER * 2)
        assertThat(calls.filter { it == "started" || it == "ended" }).containsExactly("started", "started", "ended")
    }

    @Test
    fun `init returns at once`() = runTest {
        val node = nodeScope()
        var isAfterInit = false
        node.launch {
            service.init()
            isAfterInit = true
        }
        runCurrent()
        assertThat(isAfterInit).isTrue()
        node.cancel()
    }

    @Test
    fun `a node made anew while the old one goes does not end the hooks`() = runTest {
        val service = aService(client = aClient())
        val old = nodeScope()
        old.launch { service.init() }
        runCurrent()
        val new = nodeScope()
        new.launch { service.init() }
        runCurrent()
        old.cancel()
        runCurrent()
        // The tasks go on: they are the session's, not the old node's
        assertThat(calls).containsExactly("started", "task")

        new.cancel()
        advanceTimeBy(HANDOVER * 2)
        assertThat(calls).containsExactly("started", "task", "task ended", "ended").inOrder()
    }

    @Test
    fun `the hooks start again with the next node after the hand-over, and the tasks with every node`() = runTest {
        val service = aService(client = aClient())
        repeat(2) {
            val node = nodeScope()
            node.launch { service.init() }
            runCurrent()
            node.cancel()
            advanceTimeBy(HANDOVER * 2)
        }
        assertThat(calls).containsExactly(
            "started",
            "task",
            "task ended",
            "ended",
            "started",
            "task",
            "task ended",
            "ended",
        ).inOrder()
    }

    @Test
    fun `a task that fails ends alone, and the next node starts it again`() = runTest {
        var runs = 0
        val failing = aService(startHooks = emptySet(), tasks = setOf(SpiralSessionTask {
            runs++
            error("boom")
        }, task))
        repeat(2) {
            val node = nodeScope()
            node.launch { failing.init() }
            runCurrent()
            assertThat(calls.last()).isEqualTo("task")
            node.cancel()
            runCurrent()
        }
        assertThat(runs).isEqualTo(2)
        assertThat(calls).containsExactly("task", "task ended", "task", "task ended").inOrder()
    }

    @Test
    fun `the next node's run waits for the last run's write to end`() = runTest {
        val log = mutableListOf<String>()
        val write = CompletableDeferred<Unit>()
        val writing = SpiralSessionTask {
            log += "run"
            withContext(NonCancellable) {
                log += "write"
                write.await()
                log += "written"
            }
            awaitCancellation()
        }
        val service = aService(startHooks = emptySet(), tasks = setOf(writing))
        val old = nodeScope()
        old.launch { service.init() }
        runCurrent()
        old.cancel()
        runCurrent()
        val new = nodeScope()
        new.launch { service.init() }
        runCurrent()
        assertThat(log).containsExactly("run", "write").inOrder()
        write.complete(Unit)
        runCurrent()
        assertThat(log).containsExactly("run", "write", "written", "run", "write", "written").inOrder()
        new.cancel()
    }

    private fun TestScope.nodeScope() = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())

    /** A client whose scope runs on the test's clock. */
    private fun TestScope.aClient() = FakeMatrixClient(sessionCoroutineScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()))

    @Test
    fun `no map configuration is provided`() = runTest {
        assertThat(SpiralCustomMapTilerConfigProvider().get().getOrThrow()).isNull()
    }
}
