/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.InvitedByResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A12-4 commit 1: the offer, and «shown» written before the platform is told. */
class DefaultInviteWelcomeOffersTest {
    private val emma = UserId("@emma:spiral.md")

    @Test
    fun `an owed welcome is offered with the inviter's profile, read first`() = runTest {
        val store = InMemoryStore()
        val offers = create(store, invitedBy = { AgentPlatformResult.Success(InvitedByResponse(true, emma.value)) })
        offers.run()
        assertThat(offers.offer.value).isEqualTo(Inviter(emma, "Emma", null))
        assertThat(store.flags()).isEqualTo(InviteWelcomeStore.Flags(hasShown = false, hasSettled = false))
    }

    @Test
    fun `shown is written before the platform is told, and a failed write is tried again at the next start, never shown again`() = runTest {
        val store = InMemoryStore()
        val writes = mutableListOf<InviteWelcomeStore.Flags>()
        var answer: AgentPlatformResult<Unit> = failure()
        val offers = create(store, invitedBy = { AgentPlatformResult.Success(InvitedByResponse(true, emma.value)) }, welcomed = {
            writes += store.state
            answer
        })
        offers.run()
        offers.onShown()
        offers.onShown()
        // The write runs in the session's scope, which outlives the screen
        testScheduler.advanceUntilIdle()
        assertThat(writes).containsExactly(InviteWelcomeStore.Flags(hasShown = true, hasSettled = false))
        assertThat(store.flags().hasSettled).isFalse()
        // The next session start: nothing is offered, the write is tried again, and its success settles
        answer = AgentPlatformResult.Success(Unit)
        val next = create(store, invitedBy = { error("not asked") }, welcomed = { answer })
        next.run()
        assertThat(next.offer.value).isNull()
        assertThat(store.flags().hasSettled).isTrue()
    }

    @Test
    fun `a failed read offers nothing and settles nothing`() = runTest {
        val store = InMemoryStore()
        val offers = create(store, invitedBy = { failure() })
        offers.run()
        assertThat(offers.offer.value).isNull()
        assertThat(store.flags()).isEqualTo(InviteWelcomeStore.Flags(hasShown = false, hasSettled = false))
    }

    @Test
    fun `invited by oneself, or owed nothing, settles without a welcome`() = runTest {
        for (response in listOf(InvitedByResponse(true, A_USER_ID.value), InvitedByResponse(false, emma.value))) {
            val store = InMemoryStore()
            val offers = create(store, invitedBy = { AgentPlatformResult.Success(response) })
            offers.run()
            assertThat(offers.offer.value).isNull()
            assertThat(store.flags().hasSettled).isTrue()
        }
    }

    @Test
    fun `a rebuilt flow running the task again asks once`() = runTest {
        var asked = 0
        val offers = create(InMemoryStore(), invitedBy = {
            asked++
            AgentPlatformResult.Success(InvitedByResponse(false, null))
        })
        offers.run()
        offers.run()
        assertThat(asked).isEqualTo(1)
    }

    // Review finding 8
    @Test
    fun `a run cancelled before its end is run again`() = runTest {
        var asked = 0
        val offers = create(InMemoryStore(), invitedBy = {
            asked++
            AgentPlatformResult.Success(InvitedByResponse(true, emma.value))
        })
        val first = launch { offers.run() }
        // The logged-in flow goes with the screen while the platform is asked
        runCurrent()
        first.cancel()
        offers.run()
        assertThat(offers.offer.value?.userId).isEqualTo(emma)
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `closing takes the offer away`() = runTest {
        val offers = create(InMemoryStore(), invitedBy = { AgentPlatformResult.Success(InvitedByResponse(true, emma.value)) })
        offers.run()
        offers.onClosed()
        assertThat(offers.offer.value).isNull()
    }

    private fun failure() = AgentPlatformResult.Failure(AgentPlatformError.Network("offline", mayHaveBeenSent = false))

    // Hardening 5: the session graph, and the offers in it, is made anew with every recreated activity (a font size change)
    @Test
    fun `a new session graph over the same client asks nothing again, and keeps the offer on screen`() = runTest {
        var asked = 0
        val client = aClient()
        val memory = InviteWelcomeMemory()
        val invitedBy = {
            asked++
            AgentPlatformResult.Success(InvitedByResponse(true, emma.value))
        }
        create(InMemoryStore(), invitedBy, client = client, memory = memory).run()

        val recreated = create(InMemoryStore(), invitedBy, client = client, memory = memory)
        // Before its task runs, the recreated flow already has the offer: the welcome on screen isn't taken away
        assertThat(recreated.offer.value?.userId).isEqualTo(emma)
        recreated.run()
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `shown on a recreated flow is written once for the client`() = runTest {
        val writes = mutableListOf<Unit>()
        val client = aClient()
        val memory = InviteWelcomeMemory()
        val welcomed = {
            writes += Unit
            AgentPlatformResult.Success(Unit)
        }
        val owed = { AgentPlatformResult.Success(InvitedByResponse(true, emma.value)) }
        val first = create(InMemoryStore(), owed, welcomed, client, memory).apply { run() }
        first.onShown()
        create(InMemoryStore(), owed, welcomed, client, memory).onShown()
        testScheduler.advanceUntilIdle()
        assertThat(writes).hasSize(1)
    }

    @Test
    fun `a new client, a sign-in or a launch, asks again`() = runTest {
        var asked = 0
        val memory = InviteWelcomeMemory()
        val invitedBy = {
            asked++
            AgentPlatformResult.Success(InvitedByResponse(false, null))
        }
        create(InMemoryStore(), invitedBy, memory = memory).run()
        create(InMemoryStore(), invitedBy, memory = memory).run()
        assertThat(asked).isEqualTo(2)
    }

    private fun aClient() = FakeMatrixClient().apply { givenGetProfileResult(emma, Result.success(MatrixUser(emma, "Emma"))) }

    private fun TestScope.create(
        store: InviteWelcomeStore,
        invitedBy: () -> AgentPlatformResult<InvitedByResponse>,
        welcomed: () -> AgentPlatformResult<Unit> = { AgentPlatformResult.Success(Unit) },
        client: FakeMatrixClient = aClient(),
        memory: InviteWelcomeMemory = InviteWelcomeMemory(),
    ): DefaultInviteWelcomeOffers {
        return DefaultInviteWelcomeOffers(
            platform = FakeAgentPlatformClient(me = FakeMeApi(getInvitedByResult = invitedBy, markInviteWelcomedResult = welcomed)),
            matrixClient = client,
            store = store,
            sessionCoroutineScope = this,
            memory = memory,
        )
    }

    private class InMemoryStore : InviteWelcomeStore {
        var state = InviteWelcomeStore.Flags(hasShown = false, hasSettled = false)
        override suspend fun flags() = state
        override suspend fun setShown() {
            state = state.copy(hasShown = true)
        }
        override suspend fun setSettled() {
            state = state.copy(hasSettled = true)
        }
    }
}
