/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.spiral.presence.SpiralLastSeen
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * W10 § 7.5, iOS `PresenceObserverService.swift`: others are asked for in the foreground only; the screen's person every 10 s, list rows
 * every 30 s, on a 5 s tick; at most 4 at once; never oneself, nor whom Rust calls a bridge; a 403 keeps a user out for 10 minutes; a failure
 * is not "offline". Time is the test's virtual clock; each request takes 100 ms unless held.
 */
class PolledPeoplePresenceTest {
    private val me = UserId("@me:spiral.md")
    private val alice = UserId("@alice:spiral.md")
    private val bob = UserId("@bob:spiral.md")
    private val carol = UserId("@carol:spiral.md")
    private val assistant = UserId("@assistant-me:spiral.md")

    /** What the server answers, and who was asked when. */
    private class FakeSpiralPresenceService(private val clock: () -> Long) : SpiralPresenceService {
        var answer: (UserId) -> Result<SpiralUserPresence> = { Result.success(offline(it, 10.minutes)) }
        val asked = mutableListOf<Pair<UserId, Long>>()
        var inFlight = 0
        var maxInFlight = 0

        /** While set and not complete, every request waits for it. */
        var hold: CompletableDeferred<Unit>? = null

        fun askedFor(userId: UserId) = asked.count { it.first == userId }

        override suspend fun getPresence(userId: UserId): Result<SpiralUserPresence> {
            asked += userId to clock()
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                hold?.await() ?: delay(100)
            } finally {
                inFlight--
            }
            return answer(userId)
        }

        override suspend fun setOwnPresence(state: SpiralPresenceState, immediate: Boolean): Result<Unit> = error("not others' presence")
    }

    private fun TestScope.server() = FakeSpiralPresenceService { testScheduler.currentTime }

    private fun TestScope.presence(
        server: FakeSpiralPresenceService,
        isInForeground: MutableStateFlow<Boolean> = MutableStateFlow(true),
        accountKind: (String) -> SpiralAccountKind = accountKinds(),
    ) = PolledPeoplePresence(
        presenceService = server,
        ownUserId = me,
        accountKind = accountKind,
        isInForeground = isInForeground,
        scope = backgroundScope,
        now = { Instant.ofEpochMilli(testScheduler.currentTime) },
    )

    /** Moves the virtual clock to [at] since the test's start. */
    private fun TestScope.at(at: Duration) {
        advanceTimeBy(at.inWholeMilliseconds - testScheduler.currentTime)
        runCurrent()
    }

    // Cadence

    @Test
    fun `the screen's person is asked at once, then every 10 s, and no more once nobody shows them`() = runTest {
        val server = server()
        val people = presence(server)
        val shown = backgroundScope.launch { people.observePerson(alice).collect {} }
        at(1.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(1)
        at(9.5.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(1)
        at(15.5.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(2)
        at(25.5.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(3)
        shown.cancel()
        at(2.minutes)
        assertThat(server.askedFor(alice)).isEqualTo(3)
    }

    @Test
    fun `list rows are asked at once, then every 30 s, not every 10`() = runTest {
        val server = server()
        val people = presence(server)
        backgroundScope.launch { people.observeRows(setOf(bob)).collect {} }
        at(1.seconds)
        assertThat(server.askedFor(bob)).isEqualTo(1)
        at(29.5.seconds)
        assertThat(server.askedFor(bob)).isEqualTo(1)
        at(35.5.seconds)
        assertThat(server.askedFor(bob)).isEqualTo(2)
        at(59.5.seconds)
        assertThat(server.askedFor(bob)).isEqualTo(2)
        at(65.5.seconds)
        assertThat(server.askedFor(bob)).isEqualTo(3)
    }

    // Foreground

    @Test
    fun `nothing is asked in the background, and the shown are asked at once on return`() = runTest {
        val server = server()
        val isInForeground = MutableStateFlow(false)
        val people = presence(server, isInForeground)
        backgroundScope.launch { people.observePerson(alice).collect {} }
        backgroundScope.launch { people.observeRows(setOf(bob)).collect {} }
        at(2.minutes)
        assertThat(server.asked).isEmpty()

        isInForeground.value = true
        at(2.minutes + 1.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(1)
        assertThat(server.askedFor(bob)).isEqualTo(1)

        isInForeground.value = false
        at(10.minutes)
        assertThat(server.asked).hasSize(2)

        isInForeground.value = true
        at(10.minutes + 1.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(2)
        assertThat(server.askedFor(bob)).isEqualTo(2)
    }

    @Test
    fun `a return within moments asks the shown at once, though they aren't due yet`() = runTest {
        val server = server()
        val isInForeground = MutableStateFlow(true)
        val people = presence(server, isInForeground)
        backgroundScope.launch { people.observePerson(alice).collect {} }
        backgroundScope.launch { people.observeRows(setOf(bob)).collect {} }
        at(1.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(1)
        assertThat(server.askedFor(bob)).isEqualTo(1)

        // Away for three seconds: the person is due again in 10 s, the row in 30 s, and both are asked on return all the same
        isInForeground.value = false
        at(2.seconds)
        isInForeground.value = true
        at(5.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(2)
        assertThat(server.askedFor(bob)).isEqualTo(2)
    }

    // Load

    @Test
    fun `at most four requests at once, and the rest are asked after them`() = runTest {
        val server = server()
        val hold = CompletableDeferred<Unit>()
        server.hold = hold
        val people = presence(server)
        val rows = (1..10).map { UserId("@person$it:spiral.md") }.toSet()
        backgroundScope.launch { people.observeRows(rows).collect {} }
        at(1.seconds)
        assertThat(server.inFlight).isEqualTo(4)
        assertThat(server.asked).hasSize(4)

        hold.complete(Unit)
        at(2.seconds)
        assertThat(server.asked.map { it.first }.toSet()).isEqualTo(rows)
        assertThat(server.maxInFlight).isEqualTo(4)
    }

    @Test
    fun `a user being asked isn't asked again while the answer is on its way, however long it takes`() = runTest {
        val server = server()
        val hold = CompletableDeferred<Unit>()
        server.hold = hold
        val people = presence(server)
        backgroundScope.launch { people.observePerson(alice).collect {} }
        // Two and a half intervals of a screen's person
        at(25.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(1)
        assertThat(server.maxInFlight).isEqualTo(1)

        hold.complete(Unit)
        at(31.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(2)
    }

    // Who

    @Test
    fun `never oneself nor whom Rust calls a bridge, but an agent, a service and another server's account`() = runTest {
        val server = server()
        val puppet = UserId("@puppet:spiral.md")
        val bot = UserId("@bot:spiral.md")
        val official = UserId("@spiral:spiral.md")
        val elsewhere = UserId("@telegram_123456:other.org")
        val people = presence(
            server,
            accountKind = accountKinds(
                puppet.value to SpiralAccountKind.BRIDGE,
                bot.value to SpiralAccountKind.BRIDGE,
                assistant.value to SpiralAccountKind.ASSISTANT,
                official.value to SpiralAccountKind.SERVICE,
            ),
        )
        backgroundScope.launch { people.observeRows(setOf(me, alice, puppet, bot, assistant, official, elsewhere)).collect {} }
        backgroundScope.launch { people.observePerson(me).collect {} }
        backgroundScope.launch { people.observePerson(puppet).collect {} }
        at(2.minutes)
        assertThat(server.asked.map { it.first }.toSet()).containsExactly(alice, assistant, official, elsewhere)
    }

    // Failures

    @Test
    fun `a 403 keeps the user out for ten minutes, and what was known of them goes`() = runTest {
        val server = server()
        var refuse = false
        server.answer = { if (refuse) Result.failure(forbidden()) else Result.success(online(it)) }
        val people = presence(server)
        val seen = mutableListOf<Presence?>()
        backgroundScope.launch { people.observePerson(alice).collect { seen += it } }
        at(1.seconds)
        assertThat(seen.last()?.isOnline).isTrue()

        refuse = true
        // Asked again at about 10 s, and refused
        at(15.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(2)
        val refusedAt = server.asked.last().second
        assertThat(seen.last()).isNull()

        at((refusedAt + 9.5.minutes.inWholeMilliseconds).milliseconds)
        assertThat(server.askedFor(alice)).isEqualTo(2)
        at((refusedAt + 10.minutes.inWholeMilliseconds + 6.seconds.inWholeMilliseconds).milliseconds)
        assertThat(server.askedFor(alice)).isEqualTo(3)
    }

    @Test
    fun `a failure is not offline - the last answer stays, and the user is asked again as usual`() = runTest {
        val server = server()
        var fail = false
        server.answer = { if (fail) Result.failure(ClientException.Generic("error sending request for url", null)) else Result.success(online(it)) }
        val people = presence(server)
        val seen = mutableListOf<Presence?>()
        val online = mutableListOf<Set<UserId>>()
        backgroundScope.launch { people.observePerson(alice).collect { seen += it } }
        backgroundScope.launch { people.observe(setOf(alice)).collect { online += it } }
        at(1.seconds)
        assertThat(seen.last()?.isOnline).isTrue()

        fail = true
        at(25.5.seconds)
        assertThat(server.askedFor(alice)).isAtLeast(3)
        assertThat(seen.last()?.isOnline).isTrue()
        assertThat(seen.filterNotNull().none { it.state != Presence.State.Online }).isTrue()
        assertThat(online.last()).containsExactly(alice)
    }

    @Test
    fun `a refusal other than a 403 keeps the last answer and keeps the user asked as usual`() = runTest {
        for (error in listOf(unknownToken(), limitExceeded())) {
            val server = server()
            var fail = false
            server.answer = { if (fail) Result.failure(error) else Result.success(online(it)) }
            val people = presence(server)
            val seen = mutableListOf<Presence?>()
            val shown = backgroundScope.launch { people.observePerson(alice).collect { seen += it } }
            val start = testScheduler.currentTime.milliseconds
            at(start + 1.seconds)
            assertThat(seen.last()?.isOnline).isTrue()

            fail = true
            // Refused at about 10 s, and asked again at about 20 s: no ten minutes' pause
            at(start + 25.5.seconds)
            assertThat(server.askedFor(alice)).isEqualTo(3)
            assertThat(seen.last()?.isOnline).isTrue()
            assertThat(seen.filterNotNull().none { it.state != Presence.State.Online }).isTrue()
            shown.cancel()
        }
    }

    @Test
    fun `a user whose every read failed stays unknown, never offline`() = runTest {
        val server = server()
        server.answer = { Result.failure(ClientException.Generic("error sending request for url", null)) }
        val people = presence(server)
        val seen = mutableListOf<Presence?>()
        val rows = mutableListOf<Map<UserId, Presence>>()
        backgroundScope.launch { people.observePerson(alice).collect { seen += it } }
        backgroundScope.launch { people.observeRows(setOf(bob)).collect { rows += it } }
        at(35.5.seconds)
        assertThat(server.askedFor(alice)).isAtLeast(3)
        assertThat(server.askedFor(bob)).isEqualTo(2)
        assertThat(seen.filterNotNull()).isEmpty()
        assertThat(rows.all { it.isEmpty() }).isTrue()
    }

    // Answers

    @Test
    fun `an answer that shows the same is not news`() = runTest {
        val server = server()
        var asked = 0
        server.answer = { Result.success(online(it, lastActiveAgo = (++asked).seconds)) }
        val people = presence(server)
        val seen = mutableListOf<Presence?>()
        backgroundScope.launch { people.observePerson(alice).collect { seen += it } }
        at(25.5.seconds)
        assertThat(server.askedFor(alice)).isEqualTo(3)
        assertThat(seen.filterNotNull()).hasSize(1)
    }

    @Test
    fun `the dot is for whom the server says is online and active - not idle, not a coarse recently`() = runTest {
        val server = server()
        server.answer = {
            Result.success(
                when (it) {
                    alice, assistant -> online(it)
                    bob -> online(it).copy(currentlyActive = false, lastActiveAgo = 3.minutes)
                    else -> online(it).copy(lastActiveAgo = null, lastSeen = SpiralLastSeen.RECENTLY)
                }
            )
        }
        val people = presence(server)
        val online = mutableListOf<Set<UserId>>()
        backgroundScope.launch { people.observe(setOf(alice, bob, carol, assistant)).collect { online += it } }
        at(1.seconds)
        assertThat(online.last()).containsExactly(alice, assistant)
    }

    @Test
    fun `a row reads as the server answered, an agent's marked as one`() = runTest {
        val server = server()
        server.answer = {
            Result.success(
                when (it) {
                    alice -> offline(it, 5.minutes)
                    else -> offline(it, null).copy(lastSeen = SpiralLastSeen.WITHIN_WEEK)
                }
            )
        }
        val people = presence(server)
        val rows = mutableListOf<Map<UserId, Presence>>()
        backgroundScope.launch { people.observeRows(setOf(alice, assistant)).collect { rows += it } }
        at(1.seconds)
        val last = rows.last()
        val answeredAt = Instant.ofEpochMilli(server.asked.first { it.first == alice }.second + 100)
        assertThat(last[alice]).isEqualTo(
            Presence(
                state = Presence.State.Offline,
                lastActiveAgoMillis = 5.minutes.inWholeMilliseconds,
                currentlyActive = false,
                lastSeenBucket = null,
                receivedAt = answeredAt,
                isAgent = false,
            )
        )
        assertThat(last[assistant]?.isAgent).isTrue()
        assertThat(last[assistant]?.lastSeenBucket).isEqualTo(Presence.LastSeenBucket.WithinWeek)
    }

    private companion object {
        fun online(userId: UserId, lastActiveAgo: Duration = 1.seconds) = SpiralUserPresence(
            userId = userId,
            state = SpiralPresenceState.ONLINE,
            statusMessage = null,
            lastActiveAgo = lastActiveAgo,
            currentlyActive = true,
            lastSeen = null,
        )

        fun offline(userId: UserId, lastActiveAgo: Duration?) = SpiralUserPresence(
            userId = userId,
            state = SpiralPresenceState.OFFLINE,
            statusMessage = null,
            lastActiveAgo = lastActiveAgo,
            currentlyActive = false,
            lastSeen = null,
        )

        fun forbidden() = ClientException.MatrixApi(ErrorKind.Forbidden, "M_FORBIDDEN", "Forbidden", null)

        /** A 401 while the token is refreshed. */
        fun unknownToken() = ClientException.MatrixApi(ErrorKind.UnknownToken(softLogout = false), "M_UNKNOWN_TOKEN", "Token is not active", null)

        /** A 429. */
        fun limitExceeded() = ClientException.MatrixApi(ErrorKind.LimitExceeded(retryAfterMs = 2_000), "M_LIMIT_EXCEEDED", "Too many requests", null)
    }
}
