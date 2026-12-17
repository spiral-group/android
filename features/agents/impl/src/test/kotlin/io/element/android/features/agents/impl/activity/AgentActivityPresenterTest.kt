/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.activity

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ActivityTarget
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.test.AN_AGENTS_INSTANT
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.AN_APPROVAL_ID
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anActivityRow
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AgentActivityPresenterTest {
    private var loadMoreResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private val store = FakeAgentsStore(loadMoreResult = { loadMoreResult })
    private val client = FakeMatrixClient(
        roomListService = FakeRoomListService(
            allRooms = FakeDynamicRoomList(
                summaries = MutableStateFlow(
                    listOf(
                        aRoomSummary(roomId = RoomId("!club:spiral.md"), name = "Book club"),
                        aRoomSummary(roomId = RoomId("!invited:spiral.md"), name = "Invited", currentUserMembership = CurrentUserMembership.INVITED),
                    )
                )
            )
        )
    )
    private val navigated = mutableListOf<Any>()
    private val navigator = object : AgentActivityNavigator {
        override fun openApproval(id: ApprovalId) {
            navigated += id
        }

        override fun openRoom(roomId: RoomId) {
            navigated += roomId
        }
    }

    private fun resource(filter: ActivityFilter = ActivityFilter.All) = AgentsResource.Activity(AN_AGENT_ID, filter)

    private fun givenActivity(vararg rows: ActivityRow, filter: ActivityFilter = ActivityFilter.All, nextCursor: String? = null) =
        store.givenLoaded(resource(filter), Paged(persistentListOf(*rows), nextCursor))

    @Test
    fun `the agent's activity of the filter it was opened with is shown and read when the page comes`() = runTest {
        createPresenter(ActivityFilter.PendingConsent).testOnScreen {
            val state = awaitLast()
            assertThat(state.filter).isEqualTo(ActivityFilter.PendingConsent)
            assertThat(state.list).isEqualTo(ActivityListState.Loading)
            assertThat(store.shown).contains(resource(ActivityFilter.PendingConsent))
            assertThat(store.refreshed).contains(resource(ActivityFilter.PendingConsent))
        }
    }

    @Test
    fun `a first page that failed is an error with Retry, never nothing yet, and Retry reads it again`() = runTest {
        store.givenRead(resource(), AgentsRead.Failed(AgentsError.Transport))
        createPresenter().testOnScreen {
            val failed = awaitLast()
            assertThat(failed.list).isEqualTo(ActivityListState.Failed)
            failed.eventSink(AgentActivityEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(resource())
        }
    }

    @Test
    fun `nothing read and nothing there is empty, and the filter says which empty`() = runTest {
        givenActivity()
        givenActivity(filter = ActivityFilter.PendingConsent)
        createPresenter().testOnScreen {
            val all = awaitLast()
            assertThat(all.list).isEqualTo(ActivityListState.Empty)
            all.eventSink(AgentActivityEvent.SelectFilter(ActivityFilter.PendingConsent))
            val pending = awaitLast()
            assertThat(pending.filter).isEqualTo(ActivityFilter.PendingConsent)
            assertThat(pending.list).isEqualTo(ActivityListState.Empty)
            assertThat(store.shown).contains(resource(ActivityFilter.PendingConsent))
            assertThat(store.shown).doesNotContain(resource())
        }
    }

    @Test
    fun `a row opens its card, else its chat when this device is in it, else nothing`() = runTest {
        givenActivity(
            anActivityRow(id = "card", outcome = ActivityOutcome.Pending, approvalId = AN_APPROVAL_ID, roomId = "!club:spiral.md"),
            anActivityRow(id = "joined", roomId = "!club:spiral.md"),
            anActivityRow(id = "invited", roomId = "!invited:spiral.md"),
            anActivityRow(id = "elsewhere", roomId = "!unknown:spiral.md"),
            anActivityRow(id = "nowhere", roomId = null),
        )
        createPresenter().testOnScreen {
            val state = awaitLast()
            val items = (state.list as ActivityListState.Rows).items.associateBy { it.row.id }
            assertThat(items.getValue("card").opens).isEqualTo(ActivityTarget.Approval(AN_APPROVAL_ID))
            assertThat(items.getValue("joined").opens).isEqualTo(ActivityTarget.Room(RoomId("!club:spiral.md")))
            assertThat(items.getValue("joined").room).isEqualTo(RoomLabel.Named("Book club"))
            assertThat(items.getValue("invited").opens).isNull()
            assertThat(items.getValue("elsewhere").opens).isNull()
            assertThat(items.getValue("elsewhere").room).isEqualTo(RoomLabel.AConversation)
            assertThat(items.getValue("nowhere").opens).isNull()
            // What the row says is the server's outcome, a card waiting is waiting
            assertThat(items.getValue("card").row.outcome).isEqualTo(ActivityOutcome.Pending)
            items.values.forEach { state.eventSink(AgentActivityEvent.SelectItem(it)) }
            assertThat(navigated).containsExactly(AN_APPROVAL_ID, RoomId("!club:spiral.md")).inOrder()
        }
    }

    @Test
    fun `the next page is asked for once at a time, a failure says so, and its tap asks again`() = runTest {
        givenActivity(anActivityRow(), nextCursor = "next")
        loadMoreResult = AgentsResult.Failure(AgentsError.Transport)
        createPresenter().testOnScreen {
            val rows = awaitLast()
            assertThat((rows.list as ActivityListState.Rows).more).isEqualTo(LoadMore.Ready)
            rows.eventSink(AgentActivityEvent.LoadMore)
            rows.eventSink(AgentActivityEvent.LoadMore)
            val failed = awaitLast()
            assertThat((failed.list as ActivityListState.Rows).more).isEqualTo(LoadMore.Failed)
            loadMoreResult = AgentsResult.Success(Unit)
            failed.eventSink(AgentActivityEvent.LoadMore)
            assertThat((awaitLast().list as ActivityListState.Rows).more).isEqualTo(LoadMore.Ready)
        }
    }

    /** A device whose room list never comes. */
    private val silentClient = FakeMatrixClient(
        roomListService = FakeRoomListService(
            allRooms = object : RoomList by FakeDynamicRoomList() {
                override val summaries = MutableSharedFlow<List<RoomSummary>>()
            }
        )
    )

    @Test
    fun `a failed first page says so at once, even before the device's room list came`() = runTest {
        store.givenRead(resource(), AgentsRead.Failed(AgentsError.Transport))
        createPresenter(matrixClient = silentClient).testOnScreen {
            assertThat(awaitLast().list).isEqualTo(ActivityListState.Failed)
        }
    }

    @Test
    fun `rows wait a while for the device's room list, then name their chat «A conversation»`() = runTest {
        givenActivity(anActivityRow(roomId = "!club:spiral.md"))
        createPresenter(matrixClient = silentClient).testOnScreen {
            assertThat(awaitLast().list).isEqualTo(ActivityListState.Loading)
            advanceTimeBy(3.seconds)
            val rows = awaitLast().list as ActivityListState.Rows
            assertThat(rows.items.single().room).isEqualTo(RoomLabel.AConversation)
            assertThat(rows.items.single().opens).isNull()
        }
    }

    private fun createPresenter(filter: ActivityFilter = ActivityFilter.All, matrixClient: MatrixClient = client) = AgentActivityPresenter(
        agentId = AN_AGENT_ID,
        initialFilter = filter,
        navigator = navigator,
        store = store,
        matrixClient = matrixClient,
        systemClock = FakeSystemClock(epochMillisResult = AN_AGENTS_INSTANT.toEpochMilliseconds()),
    )

    private var last: AgentActivityState? = null

    private suspend fun AgentActivityPresenter.testOnScreen(block: suspend TurbineTestContext<AgentActivityState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            block()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<AgentActivityState>.awaitLast(): AgentActivityState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }
}
