/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.invite

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.allowsDecline
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAssistantInviteWatchTest {
    private val ann = UserId("@assistant-ann:spiral.md")
    private val bob = UserId("@assistant-bob:other.org")
    private val annRoom = RoomId("!ann:spiral.md")
    private val bobRoom = RoomId("!bob:spiral.md")
    private val own = AgentOwnership.Own(anAgentCard(userId = ann))
    private val reading = AgentOwnership.Unknown(isReading = true)
    private val failed = AgentOwnership.Unknown(isReading = false)

    @Test
    fun `the spaces are shown only while a candidate is collected`() = runTest {
        val store = FakeAgentsStore()
        val candidates = MutableStateFlow(emptyList<AssistantInviteCandidate>())
        val watch = aWatch(store)
        watch.states(candidates).test {
            assertThat(awaitItem()).isEmpty()
            assertThat(store.shown).isEmpty()
            candidates.value = listOf(AssistantInviteCandidate(annRoom, ann))
            awaitItem()
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            candidates.value = emptyList()
            assertThat(awaitItem()).isEmpty()
            assertThat(store.shown).isEmpty()
            candidates.value = listOf(AssistantInviteCandidate(annRoom, ann))
            awaitItem()
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(store.shown).isEmpty()
    }

    @Test
    fun `the own personal assistant's invite is own, another own agent's is none`() = runTest {
        val store = FakeAgentsStore()
        store.givenOwnership(ann, own)
        aWatch(store).states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Own)
            store.givenOwnership(ann, AgentOwnership.Own(anAgentCard(userId = ann, kind = AgentKind.Other)))
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.None)
        }
    }

    @Test
    fun `someone else's is read again once, and counts after that`() = runTest {
        val store = FakeAgentsStore(rereadResult = {})
        store.givenOwnership(bob, AgentOwnership.SomeoneElses)
        val watch = aWatch(store)
        watch.states(flowOf(listOf(AssistantInviteCandidate(bobRoom, bob)))).test {
            assertThat(awaitItem()).containsExactly(bobRoom, AssistantInvite.Unconfirmed(isReading = true))
            assertThat(awaitItem()).containsExactly(bobRoom, AssistantInvite.None)
            assertThat(store.reread).containsExactly(AgentsResource.Spaces)
        }
        // Another screen asks about the same inviter: no second reread
        watch.states(flowOf(listOf(AssistantInviteCandidate(bobRoom, bob)))).test {
            assertThat(awaitItem()).containsExactly(bobRoom, AssistantInvite.None)
        }
        runCurrent()
        assertThat(store.reread).hasSize(1)
    }

    @Test
    fun `a new account's first read is someone else's, the reread finds its own assistant`() = runTest {
        lateinit var store: FakeAgentsStore
        store = FakeAgentsStore(rereadResult = { store.givenOwnership(ann, own) })
        store.givenOwnership(ann, AgentOwnership.SomeoneElses)
        aWatch(store).states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Own)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an unknown owner hides Decline for 30 s, and the end of the bound emits by itself`() = runTest {
        val store = FakeAgentsStore()
        store.givenOwnership(ann, reading)
        aWatch(store).states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            advanceTimeBy(29.seconds)
            store.givenOwnership(ann, failed)
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = false))
            advanceTimeBy(1.seconds)
            runCurrent()
            // The bound ended: read once more first
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            assertThat(awaitUntil { it[annRoom] == AssistantInvite.Undetermined }).isNotNull()
            assertThat(store.reread).containsExactly(AgentsResource.Spaces)
            // A later read doesn't hide Decline again
            store.givenOwnership(ann, reading)
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Undetermined)
            // A real answer ends it, and an unknown after it starts a new bound
            store.givenOwnership(ann, own)
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Own)
            store.givenOwnership(ann, reading)
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            advanceTimeBy(29.seconds)
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `each inviter has a bound of its own`() = runTest {
        val store = FakeAgentsStore()
        store.givenOwnership(ann, reading)
        store.givenOwnership(bob, failed)
        val candidates = MutableStateFlow(listOf(AssistantInviteCandidate(annRoom, ann)))
        val watch = aWatch(store)
        watch.states(candidates).test {
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            advanceTimeBy(20.seconds)
            candidates.value = listOf(AssistantInviteCandidate(annRoom, ann), AssistantInviteCandidate(bobRoom, bob))
            assertThat(awaitItem()).containsExactly(
                annRoom,
                AssistantInvite.Unconfirmed(isReading = true),
                bobRoom,
                AssistantInvite.Unconfirmed(isReading = false),
            )
            advanceTimeBy(10.seconds)
            runCurrent()
            assertThat(awaitUntil { it[annRoom] == AssistantInvite.Undetermined }[bobRoom]).isEqualTo(AssistantInvite.Unconfirmed(isReading = false))
            advanceTimeBy(20.seconds)
            runCurrent()
            assertThat(awaitUntil { it[bobRoom] == AssistantInvite.Undetermined }[annRoom]).isEqualTo(AssistantInvite.Undetermined)
        }
    }

    @Test
    fun `the bound outlives the screen that started it`() = runTest {
        val store = FakeAgentsStore()
        store.givenOwnership(ann, reading)
        val watch = aWatch(store)
        watch.states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            advanceTimeBy(20.seconds)
            cancelAndIgnoreRemainingEvents()
        }
        watch.states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            assertThat(awaitItem()).containsExactly(annRoom, AssistantInvite.Unconfirmed(isReading = true))
            advanceTimeBy(10.seconds)
            runCurrent()
            awaitUntil { it[annRoom] == AssistantInvite.Undetermined }
        }
    }

    @Test
    fun `showing again asks again about an owner a failed read couldn't tell`() = runTest {
        val store = FakeAgentsStore()
        store.givenOwnership(ann, failed)
        val watch = aWatch(store)
        watch.states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(store.refreshed).containsExactly(AgentsResource.Spaces)
        store.givenOwnership(ann, reading)
        watch.states(flowOf(listOf(AssistantInviteCandidate(annRoom, ann)))).test {
            awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(store.refreshed).hasSize(1)
    }

    @Test
    fun `the guard refuses the own assistant and one that isn't told yet`() = runTest {
        val store = FakeAgentsStore()
        val client = FakeMatrixClient()
        client.givenGetRoomResult(annRoom, anInvite(annRoom, ann))
        val watch = aWatch(store, client)
        store.givenOwnership(ann, own)
        assertThat(watch.check(annRoom)).isEqualTo(AssistantInvite.Own)
        assertThat(watch.allowsDecline(annRoom)).isFalse()
        store.givenOwnership(ann, reading)
        assertThat(watch.check(annRoom)).isEqualTo(AssistantInvite.Unconfirmed(isReading = true))
        advanceTimeBy(31.seconds)
        // The bound ended: the guard too reads once more before it lets the invite go
        assertThat(watch.check(annRoom)).isEqualTo(AssistantInvite.Unconfirmed(isReading = true))
        advanceTimeBy(1.seconds)
        runCurrent()
        assertThat(store.reread).containsExactly(AgentsResource.Spaces)
        assertThat(watch.check(annRoom)).isEqualTo(AssistantInvite.Undetermined)
        assertThat(watch.allowsDecline(annRoom)).isTrue()
    }

    @Test
    fun `the guard lets a person's invite through, and never one whose room is gone`() = runTest {
        val client = FakeMatrixClient()
        val person = UserId("@carol:spiral.md")
        client.givenGetRoomResult(annRoom, anInvite(annRoom, person))
        client.givenGetRoomResult(bobRoom, anInvite(bobRoom, bob, isDirect = false))
        val watch = aWatch(FakeAgentsStore(), client)
        assertThat(watch.check(annRoom)).isEqualTo(AssistantInvite.None)
        assertThat(watch.check(bobRoom)).isEqualTo(AssistantInvite.None)
        assertThat(watch.allowsDecline(RoomId("!gone:spiral.md"))).isFalse()
    }

    @Test
    fun `the guard asks someone else's again before it lets it go`() = runTest {
        val store = FakeAgentsStore(rereadResult = {})
        store.givenOwnership(bob, AgentOwnership.SomeoneElses)
        val client = FakeMatrixClient()
        client.givenGetRoomResult(bobRoom, anInvite(bobRoom, bob))
        val watch = aWatch(store, client)
        assertThat(watch.allowsDecline(bobRoom)).isFalse()
        advanceTimeBy(1.seconds)
        runCurrent()
        assertThat(store.reread).containsExactly(AgentsResource.Spaces)
        assertThat(watch.allowsDecline(bobRoom)).isTrue()
    }

    @Test
    fun `a direct invite whose inviter isn't known is never let go`() = runTest {
        val client = FakeMatrixClient()
        client.givenGetRoomResult(annRoom, FakeBaseRoom(roomId = annRoom, initialRoomInfo = aRoomInfo(id = annRoom, isDirect = true, inviter = null)))
        client.givenGetRoomResult(bobRoom, FakeBaseRoom(roomId = bobRoom, initialRoomInfo = aRoomInfo(id = bobRoom, isDirect = false, inviter = null)))
        val watch = aWatch(FakeAgentsStore(), client)
        assertThat(watch.check(annRoom)).isEqualTo(AssistantInvite.Unconfirmed(isReading = false))
        assertThat(watch.check(bobRoom)).isEqualTo(AssistantInvite.None)
    }

    private suspend fun ReceiveTurbine<ImmutableMap<RoomId, AssistantInvite>>.awaitUntil(
        predicate: (ImmutableMap<RoomId, AssistantInvite>) -> Boolean,
    ): ImmutableMap<RoomId, AssistantInvite> {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }

    private fun anInvite(roomId: RoomId, inviter: UserId, isDirect: Boolean = true) = FakeBaseRoom(
        roomId = roomId,
        initialRoomInfo = aRoomInfo(id = roomId, isDirect = isDirect, inviter = aRoomMember(userId = inviter)),
    )

    private fun TestScope.aWatch(store: FakeAgentsStore, client: FakeMatrixClient = FakeMatrixClient()) = DefaultAssistantInviteWatch(
        store = store,
        client = client,
        timeSource = testScheduler.timeSource,
        sessionCoroutineScope = backgroundScope,
    )
}
