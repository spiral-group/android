/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val defaultRetryDelay = 5.seconds
private val maxRetryDelay = 30.seconds

/**
 * How long to wait before the one retry: the server's `Retry-After`, capped so that a large value never leaves a screen waiting,
 * or 5 s when it sent none.
 */
fun AgentPlatformError.Http.retryDelay(): Duration = retryAfter?.coerceAtMost(maxRetryDelay) ?: defaultRetryDelay

/**
 * For a read nobody asked for (a screen opening, the next page): over the window (`429`), once more after `Retry-After`.
 * A read the person asked for says "slow down" instead.
 */
suspend fun <T> retryOnceWhenRateLimited(call: suspend () -> AgentPlatformResult<T>): AgentPlatformResult<T> =
    retryOnce(429, call)

/**
 * The platform's own `503` of `/tools` (`/errors/service-unavailable`): it can't act for the agent in the room yet, because the agent
 * hasn't joined it (it was invited a moment ago) or the room's kind couldn't be read; nothing was written. A proxy's bare `503` is not it.
 */
val AgentPlatformError.isRoomKindUnread: Boolean
    get() = this is AgentPlatformError.Http && status == 503 && problemType == AgentPlatformProblemType.ServiceUnavailable

/** How a `/tools` read or arm waits before it asks again; something may end the wait early (the agent's join). */
fun interface RoomKindWait {
    suspend fun wait(delay: Duration)
}

/** The waits of [retryUntilTheRoomHasAKind] when the `503` sends no `Retry-After`: 10 s in all, an agent joins on the homeserver's next delivery. */
val ROOM_KIND_RETRY_DELAYS = listOf(2.seconds, 3.seconds, 5.seconds)

/** The longest `Retry-After` a `/tools` retry follows: the contract's own value. */
private val maxRoomKindRetryAfter = 5.seconds

/**
 * A `/tools` catalog read or arm (iOS `retryingUntilTheRoomHasAKind`): while the answer [isRoomKindUnread], up to three more tries, each after
 * the `503`'s `Retry-After` (at most 5 s) or else 2, 3 and 5 s, waited through [wait]. After the last one the `503` is the answer.
 */
suspend fun <T> retryUntilTheRoomHasAKind(
    wait: RoomKindWait = RoomKindWait { delay(it) },
    call: suspend () -> AgentPlatformResult<T>,
): AgentPlatformResult<T> {
    var result = call()
    for (fallback in ROOM_KIND_RETRY_DELAYS) {
        val error = result.errorOrNull()?.takeIf { it.isRoomKindUnread } as? AgentPlatformError.Http ?: break
        wait.wait(error.roomKindRetryDelay(fallback))
        result = call()
    }
    return result
}

/** The `503`'s `Retry-After`, up to 5 s; [fallback] when it sent none, or `0`, which would spend a retry at once. */
fun AgentPlatformError.Http.roomKindRetryDelay(fallback: Duration): Duration =
    retryAfter?.takeIf { it.isPositive() }?.coerceAtMost(maxRoomKindRetryAfter) ?: fallback

private suspend fun <T> retryOnce(status: Int, call: suspend () -> AgentPlatformResult<T>): AgentPlatformResult<T> {
    val first = call()
    val error = first.errorOrNull() as? AgentPlatformError.Http
    if (error == null || error.status != status) return first
    delay(error.retryDelay())
    return call()
}

/**
 * The key of one write the person made. Keep it with the draft and send it again with every retry of that write:
 * the server then answers with what it already stored (or `/errors/idempotency-key-reused` when the content differs).
 */
fun newIdempotencyKey(): String = UUID.randomUUID().toString()
