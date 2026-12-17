/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.feed

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.FeedActivityPage
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeFeedApi
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

class FeedPushNamerTest {
    private val alice = SessionId("@alice:spiral.md")
    private val matrixClient = FakeMatrixClient(sessionId = alice)
    private val restored = CompletableDeferred<Unit>()
    private var made = 0
    private val sessionObserver = FakeSessionObserver()

    /** Restores the one client once [restored] is completed. */
    private val provider = object : MatrixClientProvider {
        override suspend fun getOrRestore(sessionId: SessionId): Result<MatrixClient> {
            restored.await()
            return Result.success(matrixClient)
        }

        override fun getOrNull(sessionId: SessionId): MatrixClient? = matrixClient
    }

    private fun TestScope.aNamer() = FeedPushNamer(
        matrixClientProvider = provider,
        agentPlatformClientFactory = {
            made++
            FakeAgentPlatformClient(feed = FakeFeedApi(getActivityResult = { _, _ -> AgentPlatformResult.Success(FeedActivityPage(emptyList(), 0)) }))
        },
        appCoroutineScope = backgroundScope,
        sessionObserver = sessionObserver,
    )

    private fun TestScope.settle() {
        advanceTimeBy(10.milliseconds)
        runCurrent()
    }

    @Test
    fun `two pushes at once make one client for the session`() = runBlocking {
        restored.complete(Unit)
        val making = AtomicInteger()
        val both = CountDownLatch(2)
        val scope = CoroutineScope(Dispatchers.Default)
        val namer = FeedPushNamer(
            matrixClientProvider = provider,
            agentPlatformClientFactory = {
                making.incrementAndGet()
                // Two makers at once would both be here; one at a time, the first waits for nobody
                both.countDown()
                both.await(500, TimeUnit.MILLISECONDS)
                FakeAgentPlatformClient(feed = FakeFeedApi(getActivityResult = { _, _ -> AgentPlatformResult.Success(FeedActivityPage(emptyList(), 0)) }))
            },
            appCoroutineScope = scope,
            sessionObserver = sessionObserver,
        )
        listOf(scope.async { namer.words(alice, "like:p1:d") }, scope.async { namer.words(alice, "comment:c1") }).awaitAll()
        scope.cancel()
        assertThat(making.get()).isEqualTo(1)
    }

    @Test
    fun `a read in flight when the session ends puts no client back`() = runTest {
        val namer = aNamer()
        backgroundScope.launch { namer.words(alice, "like:p1:d") }
        runCurrent()
        sessionObserver.onSessionDeleted(alice.value)
        restored.complete(Unit)
        settle()
        // The next read makes its own: the one made across the end wasn't kept
        backgroundScope.launch { namer.words(alice, "like:p1:d") }
        settle()
        assertThat(made).isEqualTo(2)
        // And the one made after the end is kept
        backgroundScope.launch { namer.words(alice, "like:p1:d") }
        settle()
        assertThat(made).isEqualTo(2)
    }
}
