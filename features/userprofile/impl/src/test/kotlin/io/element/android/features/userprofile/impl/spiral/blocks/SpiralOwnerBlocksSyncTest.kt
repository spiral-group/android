/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral.blocks

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.IgnoredUsersBody
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** `OwnerBlocksSyncTests.swift`, and the Android fact that an ignore list read from the flow alone can't be told from an unknown one. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpiralOwnerBlocksSyncTest {
    private val bob = UserId("@bob:spiral.md")
    private val eve = UserId("@eve:spiral.md")

    private class Rig(
        private val scope: TestScope,
        val serverList: MutableList<UserId> = mutableListOf(),
        val memory: OwnerBlocksSentMemory = OwnerBlocksSentMemory(),
    ) {
        val flow = MutableStateFlow<ImmutableList<UserId>>(persistentListOf())
        val roomListService = FakeRoomListService()
        var readFails = false
        var reads = 0
        val sent = mutableListOf<List<String>>()
        val sentAt = mutableListOf<Long>()
        var answer: () -> AgentPlatformResult<Unit> = { AgentPlatformResult.Success(Unit, 204) }
        val client = FakeMatrixClient(roomListService = roomListService, ignoredUsersFlow = flow).apply {
            readIgnoredUsersResult = {
                reads++
                if (readFails) {
                    Result.failure(IllegalStateException("offline"))
                } else {
                    // As RustMatrixClient.readIgnoredUsers: a successful read is the flow's value too
                    serverList.toImmutableList().also { flow.value = it }.let { Result.success(it) }
                }
            }
        }
        private val platform = FakeAgentPlatformClient(
            me = FakeMeApi(
                putMyIgnoredUsersResult = { body ->
                    sent += body.userIds
                    sentAt += scope.testScheduler.currentTime
                    answer()
                },
            ),
        )
        val sync = newSync()

        /** The session graph is made anew with each session node (an activity recreated): a new sync, the same client. */
        fun newSync() = SpiralOwnerBlocksSync(
            client = client,
            platform = platform,
            memory = memory,
            timeSource = scope.testScheduler.timeSource,
            debounce = 1.seconds,
            firstRetryDelay = 5.seconds,
            longestRetryDelay = 5.minutes,
        )

        /** The person blocked or unblocked someone, here or on another device: the server has it, the flow says so. */
        fun change(vararg list: String) {
            serverList.clear()
            serverList += list.map(::UserId)
            flow.value = list.map(::UserId).toImmutableList()
        }

        suspend fun synced() = roomListService.postState(RoomListService.State.Running)
    }

    private fun TestScope.rig(vararg server: String) = Rig(this, server.map(::UserId).toMutableList()).also {
        backgroundScope.launch { it.sync.run() }
    }

    @Test
    fun `nothing goes before the first sync, then the server's list once`() = runTest {
        val rig = rig(bob.value)
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).isEmpty()
        rig.synced()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value))
    }

    @Test
    fun `an unknown list never goes, also as the empty value the flow starts with`() = runTest {
        val rig = rig(bob.value)
        rig.readFails = true
        rig.synced()
        advanceTimeBy(30.minutes)
        assertThat(rig.sent).isEmpty()
        // Read again on the backoff: 5, 10, 20, … s
        assertThat(rig.reads).isGreaterThan(3)
        rig.readFails = false
        advanceTimeBy(5.minutes + 1.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value))
    }

    @Test
    fun `a burst of changes is one PUT of the last list`() = runTest {
        val rig = rig()
        rig.synced()
        advanceTimeBy(10.seconds)
        rig.sent.clear()
        rig.change(bob.value)
        advanceTimeBy(300)
        rig.change(bob.value, eve.value)
        advanceTimeBy(300)
        rig.change(eve.value)
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(eve.value))
    }

    @Test
    fun `the same list again sends nothing, a resync sends it`() = runTest {
        val rig = rig(bob.value)
        rig.synced()
        advanceTimeBy(10.seconds)
        rig.change(bob.value)
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).hasSize(1)
        rig.sync.resync()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value))
    }

    @Test
    fun `a resync before anything was read sends nothing`() = runTest {
        val rig = rig(bob.value)
        rig.readFails = true
        rig.synced()
        rig.sync.resync()
        advanceTimeBy(1.minutes)
        assertThat(rig.sent).isEmpty()
    }

    @Test
    fun `a refusal drops the list until it changes`() = runTest {
        val rig = rig(bob.value)
        rig.answer = { AgentPlatformResult.Failure(AgentPlatformError.Http(400)) }
        rig.synced()
        advanceTimeBy(30.minutes)
        assertThat(rig.sent).hasSize(1)
        rig.answer = { AgentPlatformResult.Success(Unit, 204) }
        rig.change(bob.value, eve.value)
        advanceTimeBy(10.seconds)
        assertThat(rig.sent.last()).containsExactly(bob.value, eve.value).inOrder()
    }

    @Test
    fun `a 403 is retried at 5, 10, 20 s and on to 5 minutes, and a new list goes at once`() = runTest {
        val rig = rig(bob.value)
        rig.answer = { AgentPlatformResult.Failure(AgentPlatformError.Http(403)) }
        rig.synced()
        advanceTimeBy(20.minutes)
        val gaps = rig.sentAt.zipWithNext { a, b -> (b - a + 500) / 1000 }
        assertThat(gaps.take(7)).containsExactly(5L, 10L, 20L, 40L, 80L, 160L, 300L).inOrder()
        assertThat(gaps.drop(6).toSet()).containsExactly(300L)
        val before = rig.sent.size
        rig.change(eve.value)
        advanceTimeBy(2.seconds)
        assertThat(rig.sent.size).isEqualTo(before + 1)
        assertThat(rig.sent.last()).containsExactly(eve.value)
    }

    @Test
    fun `a 404 and a lost connection are retried too`() = runTest {
        for (failure in listOf(AgentPlatformError.Http(404), AgentPlatformError.Network("IOException", mayHaveBeenSent = true))) {
            val rig = rig(bob.value)
            var failures = 1
            rig.answer = { if (failures-- > 0) AgentPlatformResult.Failure(failure) else AgentPlatformResult.Success(Unit, 204) }
            rig.synced()
            advanceTimeBy(7.seconds)
            assertThat(rig.sent).hasSize(2)
        }
    }

    @Test
    fun `a 401 stops it for the session`() = runTest {
        val rig = rig(bob.value)
        rig.answer = { AgentPlatformResult.Failure(AgentPlatformError.Http(401)) }
        rig.synced()
        advanceTimeBy(1.minutes)
        rig.change(eve.value)
        rig.sync.resync()
        advanceTimeBy(30.minutes)
        assertThat(rig.sent).hasSize(1)
    }

    @Test
    fun `one PUT at a time, and a change during it goes after it`() = runTest {
        val rig = rig(bob.value)
        var first = true
        rig.answer = {
            if (first) {
                first = false
                rig.change(eve.value)
            }
            AgentPlatformResult.Success(Unit, 204)
        }
        rig.synced()
        runCurrent()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(eve.value)).inOrder()
    }

    @Test
    fun `a change read at the very moment of a retry is sent, not dropped`() = runTest {
        // Every offset around the retry's instant, so that the read lands before, on and after it
        for (offset in -2L..2L) {
            val rig = rig(bob.value)
            var fail = true
            rig.answer = { if (fail) AgentPlatformResult.Failure(AgentPlatformError.Http(503)) else AgentPlatformResult.Success(Unit, 204) }
            rig.synced()
            advanceTimeBy(1_010)
            val retryAt = rig.sentAt.single() + 5_000
            fail = false
            // The read follows a change by the debounce
            advanceTimeBy(retryAt - 1_000 + offset - testScheduler.currentTime)
            rig.change(eve.value)
            advanceTimeBy(10.seconds)
            assertThat(rig.sent.last()).containsExactly(eve.value)
            assertThat(rig.client.ignoredUsersFlow.value).containsExactly(eve)
        }
    }

    @Test
    fun `a new session graph on the same client neither reads nor sends a list already sent`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value))
        val reads = rig.reads
        // The activity is recreated: the old graph's run ends, a new graph's run starts on the same client
        first.cancel()
        val second = backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.reads).isEqualTo(reads)
        assertThat(rig.sent).hasSize(1)
        // A change after it is still read and sent
        rig.change(bob.value, eve.value)
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value, eve.value)).inOrder()
        second.cancel()
    }

    @Test
    fun `a new session graph reads and sends when the list changed while none ran`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        first.cancel()
        rig.change(eve.value)
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(eve.value)).inOrder()
    }

    @Test
    fun `a list not sent yet is read and sent by the next session graph`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        rig.answer = { AgentPlatformResult.Failure(AgentPlatformError.Http(503)) }
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(2.seconds)
        first.cancel()
        rig.answer = { AgentPlatformResult.Success(Unit, 204) }
        val reads = rig.reads
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.reads).isGreaterThan(reads)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value))
    }

    @Test
    fun `another client, a new sign-in, reads and sends again`() = runTest {
        val memory = OwnerBlocksSentMemory()
        val one = Rig(this, mutableListOf(bob), memory)
        backgroundScope.launch { one.sync.run() }
        one.synced()
        advanceTimeBy(10.seconds)
        val two = Rig(this, mutableListOf(bob), memory)
        backgroundScope.launch { two.sync.run() }
        two.synced()
        advanceTimeBy(10.seconds)
        assertThat(two.reads).isAtLeast(1)
        assertThat(two.sent).containsExactly(listOf(bob.value))
    }

    @Test
    fun `a resync asked through an old graph after a recreation is sent by the next one`() = runTest {
        // The contact eraser runs in the session and keeps the graph's instance it was made with
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        first.cancel()
        rig.sync.resync()
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value))
    }

    @Test
    fun `a resync asked through an old graph reaches a graph already running`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        first.cancel()
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).hasSize(1)
        rig.sync.resync()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value))
    }

    @Test
    fun `a resync during a PUT, then a recreation, is still sent`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        lateinit var first: Job
        var once = true
        rig.answer = {
            if (once) {
                once = false
                // The erase lands while the list is on its way, and the activity is recreated before the resync is handled
                rig.sync.resync()
                first.cancel()
            }
            AgentPlatformResult.Success(Unit, 204)
        }
        first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).hasSize(1)
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value))
    }

    @Test
    fun `an old graph's PUT still on its way never lands after the new graph's, so the agents keep the newest list`() = runTest {
        // The server applies each PUT when it answers: the old graph's is slow, the new graph's isn't
        val applied = mutableListOf<List<String>>()
        val slow = CompletableDeferred<Unit>()
        var puts = 0
        val me = object : MeApi by FakeMeApi() {
            override suspend fun putMyIgnoredUsers(body: IgnoredUsersBody): AgentPlatformResult<Unit> {
                if (puts++ == 0) slow.await()
                applied += body.userIds
                return AgentPlatformResult.Success(Unit, 204)
            }
        }
        val rig = Rig(this, mutableListOf(bob))
        fun graph() = SpiralOwnerBlocksSync(
            client = rig.client,
            platform = FakeAgentPlatformClient(me = me),
            memory = rig.memory,
            timeSource = testScheduler.timeSource,
            debounce = 1.seconds,
            firstRetryDelay = 5.seconds,
            longestRetryDelay = 5.minutes,
        )
        val old = backgroundScope.launch { graph().run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        assertThat(puts).isEqualTo(1)
        // The activity is recreated with [bob] on its way, and the person blocks eve in that second
        old.cancel()
        rig.change(bob.value, eve.value)
        backgroundScope.launch { graph().run() }
        advanceTimeBy(10.seconds)
        slow.complete(Unit)
        advanceTimeBy(10.seconds)
        assertThat(applied.last()).isEqualTo(listOf(bob.value, eve.value))
        assertThat(rig.memory.of(rig.client).current()).isEqualTo(setOf(bob.value, eve.value))
    }

    @Test
    fun `a resync on a fresh graph that read nothing sends the list the client sent`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        first.cancel()
        val second = rig.newSync()
        backgroundScope.launch { second.run() }
        advanceTimeBy(10.seconds)
        second.resync()
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value))
    }

    @Test
    fun `a change within the debounce after a new graph starts is read and sent`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        first.cancel()
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(300)
        rig.change(bob.value, eve.value)
        advanceTimeBy(10.seconds)
        assertThat(rig.sent).containsExactly(listOf(bob.value), listOf(bob.value, eve.value)).inOrder()
    }

    @Test
    fun `a list that failed to go is not sent after the list went back to the one the agents have`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        rig.answer = { AgentPlatformResult.Failure(AgentPlatformError.Http(503)) }
        rig.change(bob.value, eve.value)
        advanceTimeBy(3.seconds)
        first.cancel()
        // Changed back on another device while nothing ran; the same instance runs again (its graph's node came back)
        rig.answer = { AgentPlatformResult.Success(Unit, 204) }
        rig.change(bob.value)
        val rerunAt = rig.sent.size
        backgroundScope.launch { rig.sync.run() }
        advanceTimeBy(30.seconds)
        assertThat(rig.sent.drop(rerunAt)).doesNotContain(listOf(bob.value, eve.value))
        assertThat(rig.sent.last()).containsExactly(bob.value)
    }

    @Test
    fun `after a failed PUT and a recreation, a list back to the one sent before is read and sent by the new graph`() = runTest {
        val rig = Rig(this, mutableListOf(bob))
        val first = backgroundScope.launch { rig.sync.run() }
        rig.synced()
        advanceTimeBy(10.seconds)
        // The failed PUT may have landed: the agents may have Bob and Eve now
        rig.answer = { AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", mayHaveBeenSent = true)) }
        rig.change(bob.value, eve.value)
        advanceTimeBy(3.seconds)
        first.cancel()
        rig.answer = { AgentPlatformResult.Success(Unit, 204) }
        rig.change(bob.value)
        val reads = rig.reads
        val before = rig.sent.size
        backgroundScope.launch { rig.newSync().run() }
        advanceTimeBy(10.seconds)
        assertThat(rig.reads).isGreaterThan(reads)
        assertThat(rig.sent.drop(before)).containsExactly(listOf(bob.value))
    }
}
