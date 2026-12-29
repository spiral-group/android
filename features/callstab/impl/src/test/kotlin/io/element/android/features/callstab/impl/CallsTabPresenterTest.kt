/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.callstab.impl

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.callstab.impl.list.CallsFound
import io.element.android.features.callstab.impl.list.CallsList
import io.element.android.features.callstab.impl.list.aCallHistoryModel
import io.element.android.features.callstab.impl.list.settle
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsResults
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.features.callstab.impl.search.ResultsEnd
import io.element.android.features.callstab.impl.search.resultsOf
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRow
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallHistory
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallHistoryState
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRecord
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRow
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import io.element.android.libraries.spiralconnection.SyncConnection
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class CallsTabPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val lifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
    private val network = FakeNetworkMonitor()

    private fun row(vararg ids: String, canDelete: Boolean = true) =
        aSpiralCallRow(*ids.map { aSpiralCallRecord("$$it") }.toTypedArray(), canDelete = canDelete)

    private suspend fun TestScope.testTab(
        history: FakeSpiralCallHistory,
        contactsPart: CallsContactsPart? = null,
        search: CallsSearch = CallsSearch(),
        validate: suspend TurbineTestContext<CallsTabState>.() -> Unit,
    ) {
        val connection = SyncConnection(FakeSyncService(SyncState.Running), FakeRoomListService(), network)
        CallsTabPresenter(aCallHistoryModel(history), search, contactsPart, connection).testWithLifecycleOwner(lifecycleOwner) {
            validate()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<CallsTabState>.await(isIt: (CallsTabState) -> Boolean): CallsTabState {
        while (true) awaitItem().let { if (isIt(it)) return it }
    }

    private suspend fun TurbineTestContext<CallsTabState>.awaitRows(count: Int) = await { (it.content as? CallsContent.Rows)?.rows?.size == count }

    private val CallsTabState.rows get() = (content as CallsContent.Rows).rows

    @Test
    fun `what a list without rows says is what is known of it`() {
        fun content(
            coverage: SpiralCallCoverage,
            unreadCalls: Int = 0,
            filter: SpiralCallFilter = SpiralCallFilter.All,
        ) = CallsList(filter, persistentListOf(), hasMore = false, coverage, unreadCalls).toContent(isPlaceholderDue = true)
        val complete = SpiralCallCoverage.Complete(0)
        assertThat(content(SpiralCallCoverage.Loading)).isEqualTo(CallsContent.Placeholders)
        assertThat(content(SpiralCallCoverage.Filling)).isEqualTo(CallsContent.Placeholders)
        // It never rests, Rust says; should it, that is no empty list
        assertThat(content(SpiralCallCoverage.Resting)).isEqualTo(CallsContent.Placeholders)
        assertThat(content(complete)).isEqualTo(CallsContent.Empty(NoRows.NoCalls))
        assertThat(content(complete, filter = SpiralCallFilter.Missed)).isEqualTo(CallsContent.Empty(NoRows.NoMissedCalls))
        mapOf(
            "offline" to content(SpiralCallCoverage.WaitingForNetwork),
            "a ring that can't be read" to content(complete, unreadCalls = 1),
            "a missed one that can't be read" to content(complete, unreadCalls = 1, filter = SpiralCallFilter.Missed),
        ).forEach { (name, content) -> assertWithMessage(name).that(content).isEqualTo(CallsContent.Empty(NoRows.NotKnown)) }
    }

    @Test
    fun `rows show whatever else is known, more are to come only when Rust says so, and they load only while it asks for them`() {
        val rows = boardRows().toImmutableList()
        mapOf(
            SpiralCallCoverage.Loading to false,
            SpiralCallCoverage.Filling to true,
            SpiralCallCoverage.Resting to false,
            SpiralCallCoverage.WaitingForNetwork to false,
            SpiralCallCoverage.Complete(0) to false,
        ).forEach { (coverage, isReading) ->
            for (hasMore in listOf(true, false)) {
                assertThat(CallsList(SpiralCallFilter.All, rows, hasMore, coverage, unreadCalls = 1).toContent(isPlaceholderDue = true))
                    .isEqualTo(CallsContent.Rows(rows, hasMore, isReading))
            }
        }
    }

    @Test
    fun `placeholders come only after a moment without an answer`() = runTest {
        val history = FakeSpiralCallHistory()
        testTab(history) {
            assertThat(awaitItem().content).isEqualTo(CallsContent.Waiting)
            assertThat(awaitItem().content).isEqualTo(CallsContent.Placeholders)
            history.subscriptions.single().state.value = aSpiralCallHistoryState(row("a"))
            awaitRows(1)
        }
    }

    @Test
    fun `the list is on the screen from the tab's start to its stop, paused too`() = runTest {
        // Another app's window has the focus, in a split screen
        lifecycleOwner.givenState(Lifecycle.State.STARTED)
        val history = FakeSpiralCallHistory()
        testTab(history) {
            awaitItem()
            settle()
            assertThat(history.calls).containsExactly("0 on")
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            lifecycleOwner.givenState(Lifecycle.State.STARTED)
            settle()
            assertThat(history.calls).containsExactly("0 on")
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            settle()
            assertThat(history.calls).containsExactly("0 on", "0 off").inOrder()
            lifecycleOwner.givenState(Lifecycle.State.STARTED)
            settle()
        }
        settle()
        // Left for another tab or a chat: off the screen, and kept
        assertThat(history.calls).containsExactly("0 on", "0 off", "0 on", "0 off").inOrder()
    }

    @Test
    fun `a tab left while the app is in the background isn't seen again`() = runTest {
        val history = FakeSpiralCallHistory()
        testTab(history) {
            awaitItem()
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            settle()
        }
        settle()
        assertThat(history.calls).containsExactly("0 on", "0 off").inOrder()
    }

    @Test
    fun `the selected calls are those the question had, whatever their rows became, and the count says calls`() = runTest {
        val deleted = mutableListOf<List<EventId>>()
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(row("b", "a"), row("c"), row("d")) },
            deleteResult = { Result.success(Unit).also { _ -> deleted += it } },
        )
        testTab(history) {
            val state = awaitRows(3)
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[0]))
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[1]))
            val selecting = await { it.selected.size == 2 }
            assertThat(selecting.selectedCallCount).isEqualTo(3)
            selecting.eventSink(CallsTabEvent.AskToDeleteSelected)
            assertThat(await { it.deletion != null }.deletion?.callIds).hasSize(3)
            // Under the question a call joins the first row, and the second goes
            history.subscriptions.single().state.value = aSpiralCallHistoryState(row("new", "b", "a"), row("d"))
            awaitRows(2).eventSink(CallsTabEvent.ConfirmDeletion)
            await { it.deletion == null }
            settle()
            assertThat(deleted.single().map { it.value }).containsExactly("\$b", "\$a", "\$c").inOrder()
        }
    }

    @Test
    fun `the title says Connecting without a network, and the rows stay`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(row("a"), coverage = SpiralCallCoverage.WaitingForNetwork) })
        testTab(history) {
            // One source with Chats: what Rust waits for says nothing by itself
            assertThat(awaitRows(1).isConnecting).isFalse()
            network.connectivity.value = NetworkStatus.Disconnected
            assertThat(await { it.isConnecting }.rows).hasSize(1)
            network.connectivity.value = NetworkStatus.Connected
            await { !it.isConnecting }
        }
    }

    @Test
    fun `deleting a row asks, and deletes the calls it was drawn with`() = runTest {
        val deleted = mutableListOf<List<EventId>>()
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(row("b", "a"), row("c")) },
            deleteResult = { Result.success(Unit).also { _ -> deleted += it } },
        )
        testTab(history) {
            val state = awaitRows(2)
            state.eventSink(CallsTabEvent.AskToDelete(state.rows.first()))
            assertThat(await { it.deletion != null }.deletion?.callIds?.map { it.value }).containsExactly("\$b", "\$a").inOrder()
            assertThat(deleted).isEmpty()
            // One more call joins the row under the question
            history.subscriptions.single().state.value = aSpiralCallHistoryState(row("new", "b", "a"), row("c"))
            await { it.rows.first().callIds.size == 3 }.eventSink(CallsTabEvent.ConfirmDeletion)
            assertThat(await { it.deletion == null }.rows).hasSize(2)
            settle()
            assertThat(deleted.single().map { it.value }).containsExactly("\$b", "\$a").inOrder()
        }
    }

    @Test
    fun `a dismissed question deletes nothing, and a call that goes on is never asked about`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(row("live", canDelete = false), row("a")) })
        testTab(history) {
            val state = awaitRows(2)
            state.eventSink(CallsTabEvent.AskToDelete(state.rows[1]))
            await { it.deletion != null }.eventSink(CallsTabEvent.DismissDeletion)
            await { it.deletion == null }
            state.eventSink(CallsTabEvent.AskToDelete(state.rows[0]))
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[0]))
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[1]))
            val selecting = await { it.isSelecting }
            assertThat(selecting.selected.map { it.value }).containsExactly("\$a")
            assertThat(selecting.deletion).isNull()
        }
    }

    @Test
    fun `several rows are selected and deleted at once, in the list's order`() = runTest {
        val deleted = mutableListOf<List<EventId>>()
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(row("a"), row("c", "b"), row("d")) },
            deleteResult = { Result.success(Unit).also { _ -> deleted += it } },
        )
        testTab(history) {
            val state = awaitRows(3)
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[1]))
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[2]))
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[0]))
            state.eventSink(CallsTabEvent.ToggleSelection(state.rows[2]))
            val selecting = await { it.selected.size == 2 && state.rows[0].id in it.selected }
            assertThat(selecting.isSelecting).isTrue()
            selecting.eventSink(CallsTabEvent.AskToDeleteSelected)
            await { it.deletion != null }.eventSink(CallsTabEvent.ConfirmDeletion)
            val after = await { it.deletion == null && !it.isSelecting }
            assertThat(after.rows).hasSize(3)
            settle()
            assertThat(deleted.single().map { it.value }).containsExactly("\$a", "\$c", "\$b").inOrder()
        }
    }

    @Test
    fun `a row stays selected as a new call joins it, and one that goes or rings is out of the selection`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(row("a"), row("b")) })
        testTab(history) {
            val state = awaitRows(2)
            state.rows.forEach { state.eventSink(CallsTabEvent.ToggleSelection(it)) }
            await { it.selected.size == 2 }
            history.subscriptions.single().state.value = aSpiralCallHistoryState(row("new", "a"), row("b"))
            assertThat(await { it.rows.first().callIds.size == 2 }.selected).hasSize(2)
            history.subscriptions.single().state.value = aSpiralCallHistoryState(row("new", "a"), row("b", canDelete = false))
            assertThat(await { it.selected.size == 1 }.selected.map { it.value }).containsExactly("\$a")
            history.subscriptions.single().state.value = aSpiralCallHistoryState(row("b"))
            assertThat(awaitRows(1).selected.map { it.value }).doesNotContain("\$a")
        }
    }

    @Test
    fun `a failed deletion is said until it is dismissed`() = runTest {
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(row("a")) },
            deleteResult = { Result.failure(AN_EXCEPTION) },
        )
        testTab(history) {
            val state = awaitRows(1)
            state.eventSink(CallsTabEvent.AskToDelete(state.rows.single()))
            await { it.deletion != null }.eventSink(CallsTabEvent.ConfirmDeletion)
            val failed = await { it.hasDeleteFailed }
            assertThat(failed.rows).hasSize(1)
            failed.eventSink(CallsTabEvent.DismissDeleteFailure)
            await { !it.hasDeleteFailed }
        }
    }

    @Test
    fun `the filter is Rust's to apply, and stays reachable when it leaves nothing`() = runTest {
        val history = FakeSpiralCallHistory(
            initialState = { if (it == SpiralCallFilter.All) aSpiralCallHistoryState(row("a")) else aSpiralCallHistoryState() },
        )
        testTab(history) {
            val state = awaitRows(1)
            state.eventSink(CallsTabEvent.LoadMore)
            state.eventSink(CallsTabEvent.Choose(CallsChip.Missed))
            val missed = await { it.content is CallsContent.Empty }
            assertThat(missed.filter).isEqualTo(SpiralCallFilter.Missed)
            assertThat(history.calls).containsExactly("0 on", "0 more", "1 on", "0 closed").inOrder()
        }
    }

    private val CallsTabState.results get() = (answer as? CallsAnswer.Results)?.results

    private suspend fun TurbineTestContext<CallsTabState>.awaitResults(isIt: (CallsResults) -> Boolean) = await { it.results?.let(isIt) == true }.results!!

    private fun CallsSearch.type(text: String) {
        input.setTextAndPlaceCursorAtEnd(text)
        Snapshot.sendApplyNotifications()
    }

    /** The search's list, which is the last one. */
    private fun FakeSpiralCallHistory.answer(query: String, vararg rows: SpiralCallRow, coverage: SpiralCallCoverage = SpiralCallCoverage.Complete(0)) {
        subscriptions.last().state.value = aSpiralCallHistoryState(*rows, coverage = coverage, query = query)
    }

    @Test
    fun `contacts and calls answer the same letters, trimmed, and closing brings the chip and its list back`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { if (it == SpiralCallFilter.Missed) aSpiralCallHistoryState(row("missed")) else null })
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart { listOf("@olena") }, search) {
            awaitItem().eventSink(CallsTabEvent.Choose(CallsChip.Missed))
            val state = await { it.chip == CallsChip.Missed && it.content is CallsContent.Rows }
            state.eventSink(CallsTabEvent.OpenSearch)
            // Nothing typed: the list as it was
            assertThat(await { it.search != null }.answer).isEqualTo(CallsAnswer.None)
            search.type(" ole ")
            settle()
            assertThat(history.subscriptions.last().filter).isEqualTo(SpiralCallFilter.All)
            history.answer("ole", row("a"), row("b"))
            val results = awaitResults { it.calls.size == 2 }
            assertThat(results.query).isEqualTo("ole")
            assertThat(results.contacts?.ids).containsExactly("@olena")
            state.eventSink(CallsTabEvent.CloseSearch)
            val closed = await { it.search == null && it.answer == CallsAnswer.None }
            assertThat(closed.chip).isEqualTo(CallsChip.Missed)
            assertThat(closed.rows).hasSize(1)
            assertThat(search.input.text.toString()).isEmpty()
        }
    }

    @Test
    fun `an answer to the letters before isn't taken for the new ones', and contacts don't wait for it`() = runTest {
        val history = FakeSpiralCallHistory()
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart { query -> List(5 - query.length) { "@$it" } }, search) {
            awaitItem().eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            search.type("o")
            settle()
            history.answer("o", row("a"), row("b"))
            awaitResults { it.calls.size == 2 }
            search.type("ol")
            val next = awaitResults { it.query == "ol" }
            assertThat(next.contacts?.ids).hasSize(3)
            assertThat(next.calls).isEmpty()
            // Rust hasn't said that there is none
            assertThat(next.end).isNull()
            history.answer("o", row("a"), row("b"), row("c"))
            settle()
            history.answer("ol", row("b"))
            assertThat(awaitResults { it.calls.isNotEmpty() }.calls.map { it.id.value }).containsExactly("\$b")
        }
    }

    @Test
    fun `no group blinks at a letter, as what was found stays until both halves answer the next one`() = runTest {
        val history = FakeSpiralCallHistory()
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart { listOf("@olena") }, search) {
            awaitItem().eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            search.type("o")
            settle()
            history.answer("o", row("a"), row("b"))
            awaitResults { it.calls.size == 2 }
            search.type("ol")
            testScheduler.runCurrent()
            history.answer("ol", row("b"))
            // Every state on the way has calls: those of the letters before, then the new ones'
            while (true) {
                val results = awaitItem().results!!
                assertThat(results.calls).isNotEmpty()
                if (results.query == "ol") break
            }
        }
    }

    @Test
    fun `«No results» is said when nobody answers and every call was looked through, whatever can't be read`() {
        fun end(
            coverage: SpiralCallCoverage?,
            contacts: ContactsAnswer? = FakeContactsAnswer("zzz"),
            unreadCalls: Int = 0,
            hasContacts: Boolean = true,
        ) = resultsOf(
            query = "zzz",
            contacts = contacts,
            hasContacts = hasContacts,
            found = coverage?.let { CallsFound("zzz", CallsList(SpiralCallFilter.All, persistentListOf(), hasMore = false, it, unreadCalls)) },
        ).end
        val complete = SpiralCallCoverage.Complete(0)
        assertThat(end(complete)).isEqualTo(ResultsEnd.NoResults)
        // Rings whose keys never come have no row in the list either; the empty tab stays stricter (`what a list without rows says`)
        assertThat(end(complete, unreadCalls = 3)).isEqualTo(ResultsEnd.NoResults)
        assertThat(end(complete, contacts = null, hasContacts = false)).isEqualTo(ResultsEnd.NoResults)
        assertThat(end(complete, contacts = FakeContactsAnswer("zzz", "@olena"))).isNull()
        // Not known isn't none
        val looking = FakeContactsAnswer("zzz", isWhole = false)
        assertThat(end(complete, contacts = null)).isEqualTo(ResultsEnd.LookingInContacts)
        assertThat(end(complete, contacts = looking)).isEqualTo(ResultsEnd.LookingInContacts)
        assertThat(end(coverage = null, contacts = looking)).isEqualTo(ResultsEnd.LookingInContacts)
        assertThat(end(SpiralCallCoverage.Filling, contacts = looking)).isEqualTo(ResultsEnd.ReadingOlder)
        assertThat(end(SpiralCallCoverage.WaitingForNetwork, contacts = looking)).isEqualTo(ResultsEnd.Offline)
        // Somebody is there already: whoever else comes joins them
        assertThat(end(complete, contacts = FakeContactsAnswer("zzz", "@olena", isWhole = false))).isNull()
        assertThat(end(coverage = null)).isNull()
        assertThat(end(SpiralCallCoverage.Loading)).isNull()
        assertThat(end(SpiralCallCoverage.Resting)).isNull()
        assertThat(end(SpiralCallCoverage.Filling)).isEqualTo(ResultsEnd.ReadingOlder)
        assertThat(end(SpiralCallCoverage.WaitingForNetwork)).isEqualTo(ResultsEnd.Offline)
    }

    @Test
    fun `while Contacts may still bring somebody nobody is a spinner, not before its time, and then «No results»`() = runTest {
        val history = FakeSpiralCallHistory()
        val search = CallsSearch()
        var isWhole by mutableStateOf(false)
        testTab(history, FakeCallsContactsPart(isWhole = { isWhole }), search) {
            awaitItem().eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            search.type("zzz")
            testScheduler.runCurrent()
            history.answer("zzz")
            assertThat(awaitResults { it.query == "zzz" }.end).isNull()
            val blankSince = testScheduler.currentTime
            assertThat(awaitResults { it.end != null }.end).isEqualTo(ResultsEnd.LookingInContacts)
            assertThat(testScheduler.currentTime - blankSince).isEqualTo(250)
            // Another letter that finds nobody either: it doesn't go for a moment
            search.type("zzzz")
            testScheduler.runCurrent()
            history.answer("zzzz")
            assertThat(awaitResults { it.query == "zzzz" }.end).isEqualTo(ResultsEnd.LookingInContacts)
            isWhole = true
            Snapshot.sendApplyNotifications()
            assertThat(awaitResults { it.end != ResultsEnd.LookingInContacts }.end).isEqualTo(ResultsEnd.NoResults)
        }
    }

    @Test
    fun `the spinner takes the place of «Loading older calls…» at once`() = runTest {
        val history = FakeSpiralCallHistory()
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart(isWhole = { false }), search) {
            awaitItem().eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            search.type("zzz")
            settle()
            history.answer("zzz", coverage = SpiralCallCoverage.Filling)
            awaitResults { it.end == ResultsEnd.ReadingOlder }
            settle()
            history.answer("zzz")
            assertThat(awaitResults { it.end != ResultsEnd.ReadingOlder }.end).isEqualTo(ResultsEnd.LookingInContacts)
        }
    }

    @Test
    fun `found rows stay without a network and through a call, with what holds the older ones up under them`() = runTest {
        val history = FakeSpiralCallHistory()
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart(), search) {
            awaitItem().eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            search.type("ole")
            settle()
            // While a call goes on nothing is read, and Rust says that it is filling
            history.answer("ole", row("a"), coverage = SpiralCallCoverage.Filling)
            assertThat(awaitResults { it.calls.size == 1 }.end).isEqualTo(ResultsEnd.ReadingOlder)
            history.answer("ole", row("a"), coverage = SpiralCallCoverage.WaitingForNetwork)
            assertThat(awaitResults { it.end == ResultsEnd.Offline }.calls).hasSize(1)
            history.answer("ole", row("a"))
            assertThat(awaitResults { it.end == null }.calls).hasSize(1)
        }
    }

    @Test
    fun `choosing among what was found ends and leaves the search with its letters`() = runTest {
        val history = FakeSpiralCallHistory()
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart(), search) {
            awaitItem().eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            search.type("ole")
            settle()
            history.answer("ole", row("a"), row("b"))
            val state = await { it.results?.calls?.size == 2 }
            state.eventSink(CallsTabEvent.ToggleSelection(state.results!!.calls.first()))
            assertThat(await { it.isSelecting }.selectedCallCount).isEqualTo(1)
            state.eventSink(CallsTabEvent.EndSelection)
            assertThat(await { !it.isSelecting }.results?.query).isEqualTo("ole")
            assertThat(search.isOpen).isTrue()
        }
    }

    @Test
    fun `on Contacts' side no call is seen, nor in a search opened there until it has letters`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(row("a")) })
        val search = CallsSearch()
        testTab(history, FakeCallsContactsPart(), search) {
            val state = awaitItem()
            state.eventSink(CallsTabEvent.Choose(CallsChip.Contacts))
            await { it.chip == CallsChip.Contacts }
            settle()
            assertThat(history.calls).containsExactly("0 on", "0 off").inOrder()
            state.eventSink(CallsTabEvent.OpenSearch)
            await { it.search != null }
            settle()
            assertThat(history.calls).hasSize(2)
            search.type("ole")
            settle()
            assertThat(history.calls.drop(2)).containsExactly("1 query «ole»", "1 on").inOrder()
            state.eventSink(CallsTabEvent.CloseSearch)
            assertThat(await { it.search == null && it.answer == CallsAnswer.None }.chip).isEqualTo(CallsChip.Contacts)
            settle()
            assertThat(history.calls.takeLast(2)).containsExactly("1 off", "1 closed").inOrder()
        }
    }

    @Test
    fun `a search goes on after another tab, and the tab as it was isn't shown for a moment before it`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { if (it == SpiralCallFilter.All) aSpiralCallHistoryState(row("a")) else null })
        val search = CallsSearch().apply {
            open()
            type("ole")
        }
        testTab(history, FakeCallsContactsPart(), search) {
            assertThat(awaitItem().answer).isEqualTo(CallsAnswer.Pending)
            settle()
            history.answer("ole", row("b"))
            while (true) {
                val state = awaitItem()
                assertThat(state.answer).isNotEqualTo(CallsAnswer.None)
                if (state.results?.calls?.size == 1) break
            }
        }
        settle()
        assertThat(history.calls.last()).isEqualTo("1 off")
        assertThat(search.query).isEqualTo("ole")
    }

    @Test
    fun `nothing that is typed or found is in a log's words`() {
        val search = CallsSearch().apply {
            open()
            type("Olena")
        }
        val answer = CallsAnswer.Results(resultsOf("Olena", PreviewAnswer("Olena", "Olena" to "@olena"), hasContacts = true, found = null))
        val fromRust = aSpiralCallHistoryState(aSpiralCallRow(aSpiralCallRecord(), name = "Olena Koval"), query = "Olena")
        listOf(search, answer, aCallsTabState(search = search, answer = answer), fromRust, fromRust.rows)
            .forEach { assertThat(it.toString().lowercase()).doesNotContain("olena") }
    }
}
