/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.store

import io.element.android.libraries.agentplatform.api.RoomKindWait
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** How long after the agent's join a retry goes: the platform hears of it from the homeserver as the app does. */
internal val AGENT_JOIN_GRACE = 500.milliseconds

/**
 * The waits of one tools catalog read for its agent to join the room (iOS `RoomKindWait`, 1.0.4 dev walk). Each wait tells the screen the
 * agent is joining, unless the room already shows it joined: then the 503 is the platform catching up, or the room's kind it couldn't read,
 * and «joining» would be untrue for an agent there for weeks.
 *
 * A join ends one wait of a read, after [AGENT_JOIN_GRACE]. The waits after it are the server's own: the platform heard of a join the room saw
 * and still says no, and quick rounds would only spend the retries before it catches up.
 *
 * @param isAgentJoined whether the room shows the agent joined, asked when a wait begins: a join the room saw before the read began ends the
 * first wait too, not only one that comes during it.
 * @param onWaiting called each time the read waits for the agent's join.
 */
internal class AgentJoinWait(
    private val isAgentJoined: () -> Boolean,
    private val onWaiting: () -> Unit,
) : RoomKindWait {
    private val lock = Any()

    /** A join came since the last wait began: the next wait ends at once. */
    private var hasJoinedSinceLastWait = false
    private var hasEndedAWait = false
    private var sleeper: CompletableDeferred<Unit>? = null

    /** The agent joined the room: a wait on its way ends, or else the next one. */
    fun agentJoined() {
        val woken = synchronized(lock) {
            if (hasEndedAWait) return
            val waiting = sleeper
            if (waiting == null) {
                hasJoinedSinceLastWait = true
                return
            }
            hasEndedAWait = true
            sleeper = null
            waiting
        }
        woken.complete(Unit)
    }

    override suspend fun wait(delay: Duration) {
        startWaiting()
        val join = synchronized(lock) {
            if (hasJoinedSinceLastWait) {
                hasJoinedSinceLastWait = false
                hasEndedAWait = true
                null
            } else {
                CompletableDeferred<Unit>().also { sleeper = it }
            }
        }
        try {
            withTimeoutOrNull(delay) {
                join?.await()
                delay(minOf(delay, AGENT_JOIN_GRACE))
            }
        } finally {
            synchronized(lock) { if (sleeper === join) sleeper = null }
        }
    }

    private fun startWaiting() {
        if (isAgentJoined()) {
            synchronized(lock) { if (!hasEndedAWait) hasJoinedSinceLastWait = true }
            return
        }
        onWaiting()
    }
}
