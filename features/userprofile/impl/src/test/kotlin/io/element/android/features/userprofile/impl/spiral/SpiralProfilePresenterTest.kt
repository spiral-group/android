/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.userprofile.api.UserProfileState
import io.element.android.features.userprofile.api.spiral.AgentBlockRow
import io.element.android.features.userprofile.api.spiral.EraseMemoryState
import io.element.android.features.userprofile.api.spiral.SpiralProfileEvent
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ContactBlockView
import io.element.android.libraries.agentplatform.api.model.ContactBlocksResponse
import io.element.android.libraries.agentplatform.api.model.ContactErasureCountsBody
import io.element.android.libraries.agentplatform.api.model.DeleteMemoryResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

class SpiralProfilePresenterTest {
    private val bob = UserId("@bob:spiral.md")
    private val assistant = UserId("@assistant-ann:spiral.md")
    private val snackbars = SnackbarDispatcher()

    private class Recorder {
        val erased = mutableListOf<String>()
        val blockReads = mutableListOf<String>()
        val unblocked = mutableListOf<Pair<String, String>>()
        var resyncs = 0
    }

    private fun TestScope.presenter(
        userId: UserId = bob,
        profile: UserProfileState = aUserProfileState(userId = userId),
        store: FakeAgentsStore = FakeAgentsStore(),
        profileRead: Boolean = true,
        erase: (String) -> AgentPlatformResult<DeleteMemoryResponse> = { AgentPlatformResult.Success(erased(it, 2)) },
        blocks: (String) -> AgentPlatformResult<ContactBlocksResponse> = { AgentPlatformResult.Success(ContactBlocksResponse(emptyList(), it)) },
        unblock: (String) -> AgentsResult<Unit> = { AgentsResult.Success(Unit) },
        recorder: Recorder = Recorder(),
        peoplePresence: FakePeoplePresence = FakePeoplePresence(),
        accountKind: (String) -> SpiralAccountKind = accountKinds(),
    ): Presenter<SpiralProfileState> {
        val client = FakeMatrixClient(spiral = FakeSpiralClient(accountKindResult = accountKind)).apply {
            if (profileRead) givenGetProfileResult(userId, Result.success(MatrixUser(userId, "Bob")))
        }
        val platform = FakeAgentPlatformClient(
            me = FakeMeApi(
                deleteMeMemoryResult = {
                    recorder.erased += it
                    erase(it)
                },
                listMyBlocksResult = {
                    recorder.blockReads += it
                    blocks(it)
                },
            ),
        )
        return SpiralProfilePresenter(
            userId = userId,
            profile = { profile },
            client = client,
            agentsStore = store,
            agentsRepository = FakeAgentsRepository(unblockResult = { id, contact ->
                recorder.unblocked += id.value to contact
                unblock(id.value)
            }),
            platform = platform,
            eraser = SpiralContactMemoryEraser(
                sessionScope = backgroundScope,
                platform = platform,
                ownerBlocksResync = { recorder.resyncs++ },
                snackbarDispatcher = snackbars,
            ),
            snackbarDispatcher = snackbars,
            peoplePresence = peoplePresence,
        )
    }

    private fun erased(contact: String, count: Int) = DeleteMemoryResponse(
        contactMxid = contact,
        deletedCount = count,
        erased = ContactErasureCountsBody(0, 0, 0, 0, count, 0, 0, 0, 0, 0, 0),
        status = "purged",
    )

    /** The profile on the screen: started, as its node is. */
    private suspend fun <T> Presenter<T>.testOnScreen(block: suspend TurbineTestContext<T>.() -> Unit) =
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED), block)

    private suspend fun lastSnackbar() = snackbars.snackbarMessage.first()?.spiralText

    // P1: W10 § 7.5, iOS UserProfileScreenViewModel
    @Test
    fun `a profile has its person's presence, asked as the screen's person`() = runTest {
        val presence = FakePeoplePresence().apply { known.value = mapOf(bob to anOnlinePresence()) }
        presenter(peoplePresence = presence).testOnScreen {
            val state = consumeItemsUntilPredicate(ignoreTimeoutError = true) { it.presence != null }.last()
            assertThat(state.presence?.isOnline).isTrue()
            assertThat(presence.people.toSet()).containsExactly(bob)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a profile has a presence line unless Rust calls its person a bridge, or it is one's own`() = runTest {
        suspend fun hasLine(kind: SpiralAccountKind, isOwn: Boolean = false): Boolean {
            var line: Boolean? = null
            presenter(profile = aUserProfileState(userId = bob, isCurrentUser = isOwn), accountKind = accountKinds(bob.value to kind)).testOnScreen {
                line = consumeItemsUntilPredicate { !it.isLoading }.last().hasPresenceLine
                cancelAndIgnoreRemainingEvents()
            }
            return line!!
        }
        assertThat(hasLine(SpiralAccountKind.BRIDGE)).isFalse()
        assertThat(hasLine(SpiralAccountKind.PERSON)).isTrue()
        assertThat(hasLine(SpiralAccountKind.AGENT)).isTrue()
        assertThat(hasLine(SpiralAccountKind.SERVICE)).isTrue()
        assertThat(hasLine(SpiralAccountKind.PERSON, isOwn = true)).isFalse()
    }

    @Test
    fun `a profile's person is asked only while the profile is on the screen`() = runTest {
        val presence = FakePeoplePresence().apply { known.value = mapOf(bob to anOnlinePresence()) }
        val lifecycle = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        presenter(peoplePresence = presence).testWithLifecycleOwner(lifecycle) {
            consumeItemsUntilPredicate(ignoreTimeoutError = true) { it.presence != null }
            assertThat(presence.peopleAskedNow).containsExactly(bob)

            // Another screen over the profile, or the app in the background
            lifecycle.givenState(Lifecycle.State.CREATED)
            this@runTest.runCurrent()
            assertThat(presence.peopleAskedNow).isEmpty()

            lifecycle.givenState(Lifecycle.State.RESUMED)
            this@runTest.runCurrent()
            assertThat(presence.peopleAskedNow).containsExactly(bob)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the owner's paused agent is marked paused`() = runTest {
        val store = FakeAgentsStore().apply { givenOwnership(assistant, AgentOwnership.Own(anAgentCard(userId = assistant, isPaused = true))) }
        val presence = FakePeoplePresence().apply { known.value = mapOf(assistant to anOnlinePresence(isAgent = true)) }
        presenter(userId = assistant, store = store, peoplePresence = presence).testOnScreen {
            val state = consumeItemsUntilPredicate(ignoreTimeoutError = true) { it.presence?.isAgentPaused == true }.last()
            assertThat(state.presence?.isAgentPaused).isTrue()
            assertThat(state.presence?.isOnline).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a person is offered erase and Verify, and has no agent part`() = runTest {
        presenter().testOnScreen {
            val state = consumeItemsUntilPredicate { !it.isLoading }.last()
            assertThat(state.agent).isNull()
            assertThat(state.offersVerify).isTrue()
            assertThat(state.memory).isEqualTo(EraseMemoryState.Offered)
        }
    }

    @Test
    fun `the own profile has no erase and reads no agent blocks`() = runTest {
        val recorder = Recorder()
        presenter(profile = aUserProfileState(userId = bob, isCurrentUser = true), recorder = recorder).testOnScreen {
            val state = consumeItemsUntilPredicate { !it.isLoading }.last()
            assertThat(state.memory).isEqualTo(EraseMemoryState.Hidden)
            state.eventSink(SpiralProfileEvent.Shown)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(recorder.blockReads).isEmpty()
    }

    @Test
    fun `no agent offers Verify, only someone else's offers erase`() = runTest {
        val cases = listOf(
            AgentOwnership.Own(anAgentCard(userId = assistant)) to Pair(false, true),
            AgentOwnership.Own(anAgentCard(userId = assistant, kind = AgentKind.Other)) to Pair(false, true),
            AgentOwnership.SomeoneElses to Pair(true, false),
            AgentOwnership.Unknown(isReading = true) to Pair(false, false),
            AgentOwnership.Unknown(isReading = false) to Pair(false, false),
        )
        for ((ownership, expected) in cases) {
            val store = FakeAgentsStore().apply { givenOwnership(assistant, ownership) }
            presenter(userId = assistant, store = store).testOnScreen {
                val state = consumeItemsUntilPredicate { !it.isLoading }.last()
                val (erase, own) = expected
                assertThat(state.offersVerify).isFalse()
                assertThat(state.memory != EraseMemoryState.Hidden).isEqualTo(erase)
                assertThat(state.agent!!.isOwn).isEqualTo(own)
                assertThat(state.agent!!.isAssistant).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
            // Whose it is is read only while the page is there
            assertThat(store.shown).isEmpty()
        }
    }

    @Test
    fun `loading until our own read answers, also when it fails, which shows the id`() = runTest {
        presenter(profile = aUserProfileState(userId = bob, userName = null), profileRead = false).testOnScreen {
            assertThat(awaitItem().isLoading).isTrue()
            val state = consumeItemsUntilPredicate { !it.isLoading }.last()
            assertThat(state.displayName).isEqualTo(bob.value)
        }
    }

    @Test
    fun `erase asks first, then says what came of it`() = runTest {
        val outcomes = listOf(
            { _: String -> AgentPlatformResult.Success(erased(bob.value, 0)) } to SpiralStrings.screen_room_member_details_erase_assistant_memory_nothing,
            { _: String -> AgentPlatformResult.Success(erased(bob.value, 3)) } to SpiralStrings.screen_room_member_details_erase_assistant_memory_done,
            { _: String -> AgentPlatformResult.Failure(AgentPlatformError.Http(403)) } to
                SpiralStrings.screen_room_member_details_erase_assistant_memory_refused,
            { _: String ->
                AgentPlatformResult.Failure(
                AgentPlatformError.Http(500)
            )
            } to SpiralStrings.screen_room_member_details_erase_assistant_memory_failed,
        )
        for ((answer, text) in outcomes) {
            val recorder = Recorder()
            presenter(erase = answer, recorder = recorder).testOnScreen {
                val state = consumeItemsUntilPredicate { !it.isLoading }.last()
                // Nothing goes before the person's word
                state.eventSink(SpiralProfileEvent.ConfirmEraseMemory)
                state.eventSink(SpiralProfileEvent.EraseMemory)
                val asking = consumeItemsUntilPredicate { it.memory == EraseMemoryState.Confirming }.last()
                assertThat(recorder.erased).isEmpty()
                asking.eventSink(SpiralProfileEvent.ConfirmEraseMemory)
                consumeItemsUntilPredicate { it.memory == EraseMemoryState.Running }
                consumeItemsUntilPredicate { it.memory == EraseMemoryState.Offered }
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(recorder.erased).containsExactly(bob.value)
            assertThat((lastSnackbar() as SpiralSnackbarText.Text).resId).isEqualTo(text)
            // Whatever may have erased may have dropped the rows the owner's blocks live in; a 403 erased nothing
            val refused = text == SpiralStrings.screen_room_member_details_erase_assistant_memory_refused
            assertThat(recorder.resyncs).isEqualTo(if (refused) 0 else 1)
            snackbars.clear()
        }
    }

    @Test
    fun `the agents' blocks are read each time the page shows, and a failed read keeps them`() = runTest {
        val recorder = Recorder()
        var fails = false
        val view = ContactBlockView(agentId = "a1", agentMxid = "@agent-a:spiral.md", agentName = "Shop", blockedAt = Instant.fromEpochSeconds(0))
        presenter(
            recorder = recorder,
            blocks = {
                if (fails) {
                    AgentPlatformResult.Failure(
                    AgentPlatformError.Http(500)
                )
                } else {
                    AgentPlatformResult.Success(ContactBlocksResponse(listOf(view), it))
                }
            },
        ).testOnScreen {
            val state = consumeItemsUntilPredicate { !it.isLoading }.last()
            state.eventSink(SpiralProfileEvent.Shown)
            val read = consumeItemsUntilPredicate { it.agentBlocks.isNotEmpty() }.last()
            assertThat(read.agentBlocks).containsExactly(AgentBlockRow("a1", "Shop", isUnblocking = false))
            fails = true
            read.eventSink(SpiralProfileEvent.Shown)
            val after = consumeItemsUntilPredicate(timeout = 200.milliseconds, ignoreTimeoutError = true) { false }
            assertThat(recorder.blockReads).containsExactly(bob.value, bob.value)
            assertThat((after.lastOrNull() ?: read).agentBlocks).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an agent's block ends after the person's word, one at a time, and says so`() = runTest {
        val recorder = Recorder()
        val views = listOf("a1" to "Shop", "a2" to "Desk").map { (id, name) ->
            ContactBlockView(agentId = id, agentMxid = "@agent-$id:spiral.md", agentName = name, blockedAt = Instant.fromEpochSeconds(0))
        }
        presenter(recorder = recorder, blocks = { AgentPlatformResult.Success(ContactBlocksResponse(views, it)) }).testOnScreen {
            consumeItemsUntilPredicate { !it.isLoading }.last().eventSink(SpiralProfileEvent.Shown)
            val listed = consumeItemsUntilPredicate { it.agentBlocks.size == 2 }.last()
            listed.eventSink(SpiralProfileEvent.UnblockForAgent("a1"))
            val asked = consumeItemsUntilPredicate { it.unblockAsked != null }.last()
            assertThat(asked.unblockAsked!!.agentName).isEqualTo("Shop")
            assertThat(recorder.unblocked).isEmpty()
            asked.eventSink(SpiralProfileEvent.ConfirmUnblockForAgent)
            val unblocking = consumeItemsUntilPredicate { state -> state.agentBlocks.any { it.isUnblocking } }.last()
            // A second one waits
            unblocking.eventSink(SpiralProfileEvent.UnblockForAgent("a2"))
            val done = consumeItemsUntilPredicate { it.agentBlocks.size == 1 }.last()
            assertThat(done.unblockAsked).isNull()
            assertThat(done.agentBlocks.single().agentId).isEqualTo("a2")
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(recorder.unblocked).containsExactly("a1" to bob.value)
        assertThat((lastSnackbar() as SpiralSnackbarText.Text).arguments).containsExactly("Shop")
    }

    @Test
    fun `a failed unblock keeps the row and says so`() = runTest {
        val view = ContactBlockView(agentId = "a1", agentMxid = "@agent-a:spiral.md", agentName = "Shop", blockedAt = Instant.fromEpochSeconds(0))
        presenter(
            blocks = { AgentPlatformResult.Success(ContactBlocksResponse(listOf(view), it)) },
            unblock = { AgentsResult.Failure(AgentsError.Transport) },
        ).testOnScreen {
            consumeItemsUntilPredicate { !it.isLoading }.last().eventSink(SpiralProfileEvent.Shown)
            consumeItemsUntilPredicate { it.agentBlocks.isNotEmpty() }.last().eventSink(SpiralProfileEvent.UnblockForAgent("a1"))
            consumeItemsUntilPredicate { it.unblockAsked != null }.last().eventSink(SpiralProfileEvent.ConfirmUnblockForAgent)
            consumeItemsUntilPredicate { state -> state.agentBlocks.any { it.isUnblocking } }
            val failed = consumeItemsUntilPredicate { state -> state.agentBlocks.none { it.isUnblocking } }.last()
            assertThat(failed.agentBlocks).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat((lastSnackbar() as SpiralSnackbarText.Text).resId).isEqualTo(SpiralStrings.screen_room_member_details_agent_unblock_failed)
    }

    @Test
    fun `the rows wait as placeholders until whose it is and the agents' blocks are read`() = runTest {
        val store = FakeAgentsStore()
        presenter(userId = assistant, store = store, profile = aUserProfileState(userId = assistant, offersBlock = null)).testOnScreen {
            val first = consumeItemsUntilPredicate { !it.isLoading }.last()
            assertThat(first.areRowsLoading).isTrue()
            first.eventSink(SpiralProfileEvent.Shown)
            store.givenOwnership(assistant, AgentOwnership.SomeoneElses)
            // Still loading: Element's Block offer is still read
            val read = consumeItemsUntilPredicate(timeout = 200.milliseconds, ignoreTimeoutError = true) { false }
            assertThat((read.lastOrNull() ?: first).areRowsLoading).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        presenter(userId = assistant, store = store, profile = aUserProfileState(userId = assistant, offersBlock = true)).testOnScreen {
            consumeItemsUntilPredicate { !it.isLoading }.last().eventSink(SpiralProfileEvent.Shown)
            assertThat(consumeItemsUntilPredicate { !it.areRowsLoading }.last().agent!!.isReadingOwnership).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed read of the agents' blocks ends the placeholders too, and the own profile has none`() = runTest {
        presenter(blocks = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }).testOnScreen {
            val first = consumeItemsUntilPredicate { !it.isLoading }.last()
            assertThat(first.areRowsLoading).isTrue()
            first.eventSink(SpiralProfileEvent.Shown)
            consumeItemsUntilPredicate { !it.areRowsLoading }
        }
        presenter(profile = aUserProfileState(userId = bob, isCurrentUser = true)).testOnScreen {
            assertThat(awaitItem().areRowsLoading).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the agent spaces are shown for an agent only`() = runTest {
        val store = FakeAgentsStore()
        presenter(userId = bob, store = store).testOnScreen {
            consumeItemsUntilPredicate { !it.isLoading }
            assertThat(store.shown).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
        presenter(userId = assistant, store = store).testOnScreen {
            consumeItemsUntilPredicate { !it.isLoading }
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
