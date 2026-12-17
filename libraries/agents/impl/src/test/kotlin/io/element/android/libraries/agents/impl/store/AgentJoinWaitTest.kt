/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.agents.impl.store

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A catalog read's waits for its agent (iOS `RoomKindWait`): a join ends one wait, after the grace. */
class AgentJoinWaitTest {
    private var isJoined = false
    private var waitings = 0
    private val wait = AgentJoinWait(isAgentJoined = { isJoined }, onWaiting = { waitings++ })

    @Test
    fun `the agent's join ends the wait 500 ms later, before Retry-After`() = runTest {
        var endedAt = -1L
        launch {
            wait.wait(5.seconds)
            endedAt = currentTime
        }
        advanceTimeBy(1_200.milliseconds)
        runCurrent()
        assertThat(waitings).isEqualTo(1)
        wait.agentJoined()
        advanceTimeBy(10.seconds)
        assertThat(endedAt).isEqualTo(1_700L)
    }

    @Test
    fun `without a join the wait is the whole delay`() = runTest {
        wait.wait(5.seconds)
        assertThat(currentTime).isEqualTo(5_000L)
        assertThat(waitings).isEqualTo(1)
    }

    @Test
    fun `a join the room showed before the wait began ends the first wait at once, and says nothing of joining`() = runTest {
        isJoined = true
        wait.wait(5.seconds)
        assertThat(currentTime).isEqualTo(500L)
        // Never «joining» for an agent the room shows joined
        assertThat(waitings).isEqualTo(0)
    }

    @Test
    fun `a join between two waits ends the next one`() = runTest {
        wait.agentJoined()
        wait.wait(5.seconds)
        assertThat(currentTime).isEqualTo(500L)
    }

    @Test
    fun `one join ends one wait only, the later waits are the server's`() = runTest {
        var endedAt = -1L
        launch {
            wait.wait(5.seconds)
            wait.wait(3.seconds)
            endedAt = currentTime
        }
        advanceTimeBy(1_000.milliseconds)
        wait.agentJoined()
        advanceTimeBy(1_000.milliseconds)
        // A second join, as a member list published twice, ends nothing more
        wait.agentJoined()
        advanceTimeBy(10.seconds)
        assertThat(endedAt).isEqualTo(1_500L + 3_000L)
        assertThat(waitings).isEqualTo(2)
    }

    @Test
    fun `a delay shorter than the grace is not lengthened by a join`() = runTest {
        isJoined = true
        wait.wait(200.milliseconds)
        assertThat(currentTime).isEqualTo(200L)
    }
}
