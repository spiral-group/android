/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.agentplatform.api

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class RetriesTest {
    @Test
    fun `a rate limited read waits for Retry-After and reads once more`() = runTest {
        val results = ArrayDeque(listOf(http(429, 7.seconds), AgentPlatformResult.Success("read")))
        assertThat(retryOnceWhenRateLimited { results.removeFirst() }.getOrNull()).isEqualTo("read")
        assertThat(currentTime).isEqualTo(7_000)
    }

    @Test
    fun `the second refusal stands`() = runTest {
        var calls = 0
        val result = retryOnceWhenRateLimited {
            calls++
            http(429, 1.seconds)
        }
        assertThat(result.errorOrNull()!!.isRateLimited).isTrue()
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `the wait is 5 seconds without Retry-After and 30 at most`() {
        assertThat(AgentPlatformError.Http(429).retryDelay()).isEqualTo(5.seconds)
        assertThat(AgentPlatformError.Http(429, retryAfter = Duration.ZERO).retryDelay()).isEqualTo(Duration.ZERO)
        assertThat(AgentPlatformError.Http(429, retryAfter = 1.hours).retryDelay()).isEqualTo(30.seconds)
    }

    @Test
    fun `any other answer is not retried`() = runTest {
        var calls = 0
        listOf(
            http(503, 1.seconds),
            AgentPlatformResult.Failure(AgentPlatformError.NoPlatform()),
            AgentPlatformResult.Success("read"),
        ).forEach { answer ->
            val result = retryOnceWhenRateLimited {
                calls++
                answer
            }
            assertThat(result).isSameInstanceAs(answer)
        }
        assertThat(calls).isEqualTo(3)
        assertThat(currentTime).isEqualTo(0)
    }

    @Test
    fun `the platform's 503 of tools is tried three more times, after Retry-After capped at 5 s, else 2, 3 and 5 s`() = runTest {
        val asked = mutableListOf<Long>()
        val result = retryUntilTheRoomHasAKind<String> {
            asked += currentTime
            notJoined(retryAfter = if (asked.size == 1) 30.seconds else null)
        }
        assertThat((result.errorOrNull() as AgentPlatformError.Http).isRoomKindUnread).isTrue()
        // 5 s (30 capped), then the fallbacks of the second and third waits: 3 and 5 s
        assertThat(asked).containsExactly(0L, 5_000L, 8_000L, 13_000L).inOrder()
    }

    @Test
    fun `the retries end at the first other answer`() = runTest {
        val results = ArrayDeque(listOf(notJoined(retryAfter = 1.seconds), notJoined(retryAfter = null), AgentPlatformResult.Success("written")))
        assertThat(retryUntilTheRoomHasAKind { results.removeFirst() }.getOrNull()).isEqualTo("written")
        assertThat(currentTime).isEqualTo(1_000L + 3_000L)
        assertThat(results).isEmpty()
    }

    @Test
    fun `a Retry-After of 0 takes the fallback rather than spending a retry at once`() {
        assertThat(AgentPlatformError.Http(503, retryAfter = Duration.ZERO).roomKindRetryDelay(2.seconds)).isEqualTo(2.seconds)
        assertThat(AgentPlatformError.Http(503, retryAfter = 4.seconds).roomKindRetryDelay(2.seconds)).isEqualTo(4.seconds)
        assertThat(AgentPlatformError.Http(503, retryAfter = 1.hours).roomKindRetryDelay(2.seconds)).isEqualTo(5.seconds)
    }

    @Test
    fun `the waits go through the given wait, which may end them early`() = runTest {
        val waits = mutableListOf<Duration>()
        val results = ArrayDeque(listOf(notJoined(retryAfter = 5.seconds), AgentPlatformResult.Success("read")))
        val result = retryUntilTheRoomHasAKind(wait = { waits += it }) { results.removeFirst() }
        assertThat(result.getOrNull()).isEqualTo("read")
        assertThat(waits).containsExactly(5.seconds)
        assertThat(currentTime).isEqualTo(0)
    }

    @Test
    fun `a bare 503, a final refusal and a session control's answers are not tried again`() = runTest {
        // A proxy's 503 has no problem body; an ended call (410) and an agent no longer in the room (409) are final
        listOf(
            AgentPlatformError.Http(503, retryAfter = 5.seconds),
            AgentPlatformError.Http(503, ProblemDetails(type = "/errors/internal", title = "Internal", status = 503), retryAfter = 5.seconds),
            AgentPlatformError.Http(410, ProblemDetails(type = "/errors/gone", title = "Gone", status = 410)),
            AgentPlatformError.Http(409, ProblemDetails(type = "/errors/agent-not-in-room", title = "Agent not in room", status = 409)),
        ).forEach { refusal ->
            var calls = 0
            val result = retryUntilTheRoomHasAKind<String> {
                calls++
                AgentPlatformResult.Failure(refusal)
            }
            assertThat(calls).isEqualTo(1)
            assertThat(result.errorOrNull()).isSameInstanceAs(refusal)
            assertThat(refusal.isRoomKindUnread).isFalse()
        }
        assertThat(currentTime).isEqualTo(0)
    }

    private fun notJoined(retryAfter: Duration?): AgentPlatformResult<String> = AgentPlatformResult.Failure(
        AgentPlatformError.Http(503, ProblemDetails(type = "/errors/service-unavailable", title = "Service unavailable", status = 503), retryAfter)
    )

    private fun http(status: Int, retryAfter: Duration?): AgentPlatformResult<String> =
        AgentPlatformResult.Failure(AgentPlatformError.Http(status, retryAfter = retryAfter))
}
