/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.blocked

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.aBlockedContact
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentBlockedPresenterTest {
    private var loadMoreResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private val store = FakeAgentsStore(loadMoreResult = { loadMoreResult })
    private val snackbarDispatcher = SnackbarDispatcher()
    private val unblocked = mutableListOf<String>()
    private var unblockResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private var gate: CompletableDeferred<Unit>? = null

    /** An answer that comes after the screen is gone, left to the test. */
    private var lateAnswer: CompletableDeferred<Unit>? = null
    private val repository = object : AgentsRepository by FakeAgentsRepository() {
        override suspend fun unblock(id: AgentId, contactId: String): AgentsResult<Unit> {
            assertThat(id).isEqualTo(AN_AGENT_ID)
            unblocked += contactId
            gate?.await()
            lateAnswer?.await()
            return unblockResult
        }
    }
    private val bob = aBlockedContact(contactId = "@bob:spiral.md", displayName = "Bob")
    private val nameless = aBlockedContact(contactId = "@x:example.org", displayName = null)

    private fun givenBlocks(nextCursor: String? = null) {
        store.givenLoaded(AgentsResource.Blocks(AN_AGENT_ID), Paged(persistentListOf(bob, nameless), nextCursor))
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(anAgentCard(displayName = "Ann's assistant"))))))
    }

    @Test
    fun `the agent's blocks are shown, and a next page waits when there is one`() = runTest {
        givenBlocks(nextCursor = "c1")
        createAgentBlockedPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.agentName).isEqualTo("Ann's assistant")
            assertThat(state.list).isEqualTo(BlockedListState.Rows(persistentListOf(bob, nameless), LoadMore.Ready))
            assertThat(store.shown).containsExactly(AgentsResource.Blocks(AN_AGENT_ID))
        }
    }

    @Test
    fun `nobody blocked, and a failure that Retry reads again`() = runTest {
        store.givenLoaded(AgentsResource.Blocks(AN_AGENT_ID), Paged(persistentListOf(), null))
        createAgentBlockedPresenter().testOnScreen {
            assertThat(awaitLast().list).isEqualTo(BlockedListState.Empty)
            store.givenRead(AgentsResource.Blocks(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
            val failed = awaitLast()
            assertThat(failed.list).isEqualTo(BlockedListState.Failed)
            failed.eventSink(AgentBlockedEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.Blocks(AN_AGENT_ID))
        }
    }

    @Test
    fun `an unblock is asked about first, then done one at a time, and says so with the agent's name`() = runTest {
        givenBlocks()
        gate = CompletableDeferred()
        createAgentBlockedPresenter().testOnScreen {
            awaitLast().eventSink(AgentBlockedEvent.Unblock(bob))
            val asking = awaitLast()
            assertThat(asking.confirming).isEqualTo(bob)
            assertThat(unblocked).isEmpty()
            // Cancel sends nothing
            asking.eventSink(AgentBlockedEvent.Cancel)
            assertThat(awaitLast().confirming).isNull()
            awaitLast().eventSink(AgentBlockedEvent.Unblock(bob))
            awaitLast().eventSink(AgentBlockedEvent.Confirm)
            val unblocking = awaitLast()
            assertThat(unblocking.unblocking).isEqualTo(bob.contactId)
            // Another one waits for it
            unblocking.eventSink(AgentBlockedEvent.Unblock(nameless))
            assertThat(awaitLast().confirming).isNull()
            gate?.complete(Unit)
            val done = awaitLast()
            assertThat(done.unblocking).isNull()
            assertThat(unblocked).containsExactly(bob.contactId)
            assertThat(done.snackbarMessage?.spiralText).isEqualTo(
                SpiralSnackbarText.Text(SpiralStrings.screen_room_member_details_agent_unblock_done, listOf("Ann's assistant"))
            )
        }
    }

    @Test
    fun `an unblock outlives the screen left before the server answered`() = runTest {
        givenBlocks()
        val answer = CompletableDeferred<Unit>().also { lateAnswer = it }
        launch {
            delay(10_000)
            answer.complete(Unit)
        }
        createAgentBlockedPresenter().testOnScreen {
            awaitLast().eventSink(AgentBlockedEvent.Unblock(bob))
            awaitLast().eventSink(AgentBlockedEvent.Confirm)
            awaitLast()
        }
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(snackbarDispatcher.snackbarMessage.first()?.spiralText).isEqualTo(
            SpiralSnackbarText.Text(SpiralStrings.screen_room_member_details_agent_unblock_done, listOf("Ann's assistant"))
        )
    }

    @Test
    fun `a failed unblock keeps the row and says so`() = runTest {
        givenBlocks()
        unblockResult = AgentsResult.Failure(AgentsError.Server(500))
        createAgentBlockedPresenter().testOnScreen {
            awaitLast().eventSink(AgentBlockedEvent.Unblock(bob))
            awaitLast().eventSink(AgentBlockedEvent.Confirm)
            val state = awaitLast()
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_room_member_details_agent_unblock_failed)
            assertThat(state.list).isEqualTo(BlockedListState.Rows(persistentListOf(bob, nameless), LoadMore.None))
            assertThat(state.unblocking).isNull()
        }
    }

    @Test
    fun `a next page that failed offers Retry, which reads it again`() = runTest {
        givenBlocks(nextCursor = "c1")
        loadMoreResult = AgentsResult.Failure(AgentsError.Transport)
        createAgentBlockedPresenter().testOnScreen {
            awaitLast().eventSink(AgentBlockedEvent.LoadMore)
            assertThat((awaitLast().list as BlockedListState.Rows).more).isEqualTo(LoadMore.Failed)
            loadMoreResult = AgentsResult.Success(Unit)
            awaitLast().eventSink(AgentBlockedEvent.LoadMore)
            assertThat((awaitLast().list as BlockedListState.Rows).more).isEqualTo(LoadMore.Ready)
        }
    }

    private var last: AgentBlockedState? = null

    private suspend fun AgentBlockedPresenter.testOnScreen(block: suspend TurbineTestContext<AgentBlockedState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            try {
                block()
            } finally {
                // A write held at the gate ends even when an assertion failed, so a red test can't hang
                gate?.complete(Unit)
            }
        }
    }

    private suspend fun TurbineTestContext<AgentBlockedState>.awaitLast(): AgentBlockedState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }

    private fun createAgentBlockedPresenter() = AgentBlockedPresenter(
        agentId = AN_AGENT_ID,
        store = store,
        repository = repository,
        snackbarDispatcher = snackbarDispatcher,
    )
}
