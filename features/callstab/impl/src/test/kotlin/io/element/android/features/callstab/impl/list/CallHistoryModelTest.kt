/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.callstab.impl.list

import com.google.common.truth.Truth.assertThat
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistoryState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallHistory
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCall
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallHistoryState
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRecord
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRow
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class CallHistoryModelTest {
    private fun rows(count: Int, prefix: String = "call") = Array(count) { aSpiralCallRow(aSpiralCallRecord("$$prefix-$it")) }

    private fun CallHistoryModel.ids() = list.value?.rows?.map { it.id.value }

    @Test
    fun `nothing is asked for until the tab opens, and the background takes it off the screen`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setFilter(SpiralCallFilter.Missed)
        settle()
        assertThat(history.subscriptions).isEmpty()
        model.setVisible(true)
        model.setVisible(false)
        model.setVisible(true)
        assertThat(history.subscriptions.map { it.filter }).containsExactly(SpiralCallFilter.Missed)
        assertThat(history.calls).containsExactly("0 on", "0 off", "0 on").inOrder()
    }

    @Test
    fun `another filter's list is on the screen before the old one is closed`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        model.setFilter(SpiralCallFilter.Missed)
        assertThat(history.subscriptions.map { it.filter }).containsExactly(SpiralCallFilter.All, SpiralCallFilter.Missed).inOrder()
        assertThat(history.calls).containsExactly("0 on", "1 on", "0 closed").inOrder()
    }

    @Test
    fun `another filter's rows replace the old ones only when they are there`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { filter -> if (filter == SpiralCallFilter.All) aSpiralCallHistoryState(*rows(2)) else null })
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        settle()
        assertThat(model.ids()).containsExactly("\$call-0", "\$call-1").inOrder()
        model.setFilter(SpiralCallFilter.Missed)
        settle()
        assertThat(model.filter.value).isEqualTo(SpiralCallFilter.Missed)
        assertThat(model.list.value?.filter).isEqualTo(SpiralCallFilter.All)
        history.subscriptions[1].state.value = aSpiralCallHistoryState(*rows(1, "missed"))
        settle()
        assertThat(model.ids()).containsExactly("\$missed-0")
        assertThat(model.list.value?.filter).isEqualTo(SpiralCallFilter.Missed)
        // A last word of the closed list says nothing
        history.subscriptions[0].state.value = aSpiralCallHistoryState(*rows(9))
        settle()
        assertThat(model.ids()).containsExactly("\$missed-0")
    }

    @Test
    fun `at each change of the list the redials of deleted calls go, of this account's alone`() = runTest {
        var deleted = emptySet<EventId>()
        val asked = mutableListOf<SpiralCallQuery>()
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(*rows(1)) },
            deletedAmongResult = { calls ->
                asked += calls
                calls.map { it.callId }.filter { it in deleted }
            },
        )
        val (one, two) = SpiralCallQuery(EventId("$1"), rangMillis = 5) to SpiralCallQuery(EventId("$2"), rangMillis = null)
        val redials = FakeCallRedials(A_SESSION_ID to one, A_SESSION_ID to two, A_SESSION_ID_2 to one)
        val model = aCallHistoryModel(history, onListChanged = DeletedRedials(A_SESSION_ID, history, redials)::forget)
        settle()
        // No list, nothing to go by
        assertThat(asked).isEmpty()
        model.setVisible(true)
        settle()
        assertThat(asked).containsExactly(one, two)
        assertThat(redials.kept).hasSize(3)
        // Deleted on another device, while another tab shows
        model.setVisible(false)
        deleted = setOf(one.callId)
        history.subscriptions.single().state.value = aSpiralCallHistoryState()
        settle()
        assertThat(redials.kept).containsExactly(A_SESSION_ID to two, A_SESSION_ID_2 to one)
    }

    @Test
    fun `leaving the tab takes the list off the screen and keeps it, its rows current when the person is back`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(*rows(1)) })
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        settle()
        model.setVisible(false)
        // Blocked meanwhile, say: their row only opens the chat
        history.subscriptions.single().state.value = aSpiralCallHistoryState(aSpiralCallRow(aSpiralCallRecord("\$call-0"), tap = SpiralCallTap.OpenChat))
        settle()
        assertThat(model.list.value?.rows?.single()?.tap).isEqualTo(SpiralCallTap.OpenChat)
        model.setVisible(true)
        assertThat(history.calls).containsExactly("0 on", "0 off", "0 on").inOrder()
    }

    @Test
    fun `the end of Home closes the list, as at a sign-out, and nothing opens another`() = runTest {
        val history = FakeSpiralCallHistory()
        val home = CoroutineScope(coroutineContext + Job())
        // Ended before anything of it ran: the list is closed all the same
        val model = aCallHistoryModel(history, homeScope = home)
        model.setVisible(true)
        home.cancel()
        settle()
        assertThat(history.calls).containsExactly("0 on", "0 closed").inOrder()
        // A screen that is still there for a moment
        model.setVisible(false)
        model.setVisible(true)
        model.setFilter(SpiralCallFilter.Missed)
        assertThat(history.subscriptions).hasSize(1)
        assertThat(history.calls).hasSize(2)
    }

    @Test
    fun `an app that starts locked has its list off the screen until it is unlocked, also before it knows that it is locked`() = runTest {
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(*rows(1)) })
        val lock = FakeLockScreenService().apply {
            setLockState(LockScreenLockState.Unlocked)
            isLockStateKnown.value = false
        }
        val model = aCallHistoryModel(history, lockScreenService = lock)
        model.setVisible(true)
        settle()
        lock.setLockState(LockScreenLockState.Locked)
        settle()
        lock.isLockStateKnown.value = true
        settle()
        // The rows are there, and not seen; the PIN's screen covers the tab
        assertThat(model.ids()).hasSize(1)
        model.setVisible(false)
        assertThat(history.calls).isEmpty()
        lock.setLockState(LockScreenLockState.Unlocked)
        settle()
        assertThat(history.calls).isEmpty()
        model.setVisible(true)
        assertThat(history.calls).containsExactly("0 on")
    }

    @Test
    fun `an app that is locked on the way back has its list off the screen at that very start`() = runTest {
        val history = FakeSpiralCallHistory()
        val lock = anUnlockedApp()
        val model = aCallHistoryModel(history, lockScreenService = lock)
        model.setVisible(true)
        model.setVisible(false)
        // Locked in the background, and nothing of the tab ran since
        lock.setLockState(LockScreenLockState.Locked)
        model.setVisible(true)
        assertThat(history.calls).containsExactly("0 on", "0 off").inOrder()
        lock.setLockState(LockScreenLockState.Unlocked)
        settle()
        assertThat(history.calls).containsExactly("0 on", "0 off", "0 on").inOrder()
    }

    @Test
    fun `an app without a lock has its list on the screen once that is known, and another filter's too`() = runTest {
        val history = FakeSpiralCallHistory()
        val lock = anUnlockedApp().apply { isLockStateKnown.value = false }
        val model = aCallHistoryModel(history, lockScreenService = lock)
        model.setVisible(true)
        model.setFilter(SpiralCallFilter.Missed)
        assertThat(history.calls).containsExactly("0 closed")
        lock.isLockStateKnown.value = true
        settle()
        assertThat(history.calls).containsExactly("0 closed", "1 on").inOrder()
    }

    @Test
    fun `the filter in use chosen again asks for no other list`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        model.setFilter(SpiralCallFilter.All)
        assertThat(history.calls).containsExactly("0 on")
    }

    @Test
    fun `a search is one more list, of every call, on the screen from its first letters on and asked anew at each`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setFilter(SpiralCallFilter.Missed)
        model.setVisible(true)
        // Open, and nothing typed
        model.search("")
        settle()
        assertThat(history.calls).containsExactly("0 on")
        model.search("o")
        // Not on this thread, which is the main one
        assertThat(history.calls).containsExactly("0 on")
        settle()
        model.search("ol")
        settle()
        assertThat(history.subscriptions.map { it.filter }).containsExactly(SpiralCallFilter.Missed, SpiralCallFilter.All).inOrder()
        assertThat(history.calls).containsExactly("0 on", "1 query «o»", "1 on", "0 off", "1 query «ol»").inOrder()
        // Closed: the list as it was, on the screen before the other goes
        model.search(null)
        settle()
        assertThat(history.calls.drop(5)).containsExactly("0 on", "1 off", "1 closed").inOrder()
    }

    @Test
    fun `while letters come faster than Rust answers only the newest are asked for`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        listOf("o", "ol", "ole", "ol", "ole").forEach(model::search)
        settle()
        assertThat(history.calls).containsExactly("0 on", "1 query «ole»", "1 on", "0 off").inOrder()
    }

    @Test
    fun `Rust is asked off the main thread, as it makes the list anew where it is asked`() = runTest {
        val history = FakeSpiralCallHistory()
        // Runs only when it is told to: what is asked before that was asked on the main thread
        val waiting = ArrayDeque<Runnable>()
        val computation = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                waiting += block
            }
        }
        val model = aCallHistoryModel(history, dispatchers = testCoroutineDispatchers().copy(computation = computation))
        model.setVisible(true)
        model.search("ole")
        settle()
        assertThat(history.calls).containsExactly("0 on")
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        assertThat(history.calls).containsExactly("0 on", "1 query «ole»").inOrder()
    }

    @Test
    fun `an emptied field brings the list back and keeps the search's, for the same letters too`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        model.search("ole")
        settle()
        model.search("")
        settle()
        assertThat(history.calls.takeLast(2)).containsExactly("0 on", "1 off").inOrder()
        model.search("ole")
        settle()
        assertThat(history.subscriptions).hasSize(2)
        assertThat(history.calls.takeLast(3)).containsExactly("1 query «ole»", "1 on", "0 off").inOrder()
    }

    @Test
    fun `from Contacts no call is seen until the search has letters`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setListShown(false)
        model.setVisible(true)
        model.search("")
        settle()
        assertThat(history.calls).isEmpty()
        model.search("ole")
        settle()
        assertThat(history.calls).containsExactly("1 query «ole»", "1 on").inOrder()
        model.search(null)
        settle()
        assertThat(history.calls.drop(2)).containsExactly("1 off", "1 closed").inOrder()
    }

    @Test
    fun `another tab, an app that is left and one that is locked stop a search, and it goes on when the person is back`() = runTest {
        val history = FakeSpiralCallHistory()
        val lock = anUnlockedApp()
        val model = aCallHistoryModel(history, lockScreenService = lock)
        model.setVisible(true)
        model.search("ole")
        settle()
        model.setVisible(false)
        settle()
        assertThat(history.calls.last()).isEqualTo("1 off")
        model.setVisible(true)
        assertThat(history.calls.last()).isEqualTo("1 on")
        lock.setLockState(LockScreenLockState.Locked)
        settle()
        assertThat(history.calls.last()).isEqualTo("1 off")
        assertThat(history.calls.count { it == "0 on" }).isEqualTo(1)
    }

    @Test
    fun `a search left before Rust was asked isn't put on the screen`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        model.search("ole")
        model.search(null)
        settle()
        assertThat(history.calls).doesNotContain("1 on")
        assertThat(history.calls).contains("1 closed")
    }

    @Test
    fun `what was found says what it answers, more of it is asked of the search, and nothing of it is left after it`() = runTest {
        val history = FakeSpiralCallHistory()
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        model.search("ole")
        settle()
        val search = history.subscriptions[1]
        // Every call, from before the first query
        search.state.value = aSpiralCallHistoryState(*rows(3))
        settle()
        assertThat(model.found.value).isNull()
        search.state.value = aSpiralCallHistoryState(*rows(1), query = "ole", coverage = SpiralCallCoverage.Filling)
        settle()
        assertThat(model.found.value?.query).isEqualTo("ole")
        assertThat(model.found.value?.list?.coverage).isEqualTo(SpiralCallCoverage.Filling)
        model.loadMore()
        assertThat(history.calls.last()).isEqualTo("1 more")
        model.search(null)
        settle()
        assertThat(model.found.value).isNull()
        model.loadMore()
        assertThat(history.calls.last()).isEqualTo("0 more")
    }

    @Test
    fun `the end of Home closes a search too, and nothing opens another`() = runTest {
        val history = FakeSpiralCallHistory()
        val home = CoroutineScope(coroutineContext + Job())
        val model = aCallHistoryModel(history, homeScope = home)
        model.setVisible(true)
        model.search("ole")
        settle()
        home.cancel()
        settle()
        assertThat(history.calls.takeLast(2)).containsExactly("0 closed", "1 closed").inOrder()
        model.search(null)
        model.search("ole")
        settle()
        assertThat(history.subscriptions).hasSize(2)
    }

    @Test
    fun `a failed deletion is said, and nothing disappears`() = runTest {
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(*rows(2)) },
            deleteResult = { Result.failure(AN_EXCEPTION) },
        )
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        settle()
        assertThat(model.hasDeleteFailed.value).isFalse()
        model.delete(listOf(EventId("\$call-0")))
        settle()
        assertThat(model.hasDeleteFailed.value).isTrue()
        assertThat(model.ids()).hasSize(2)
        model.onDeleteFailureShown()
        assertThat(model.hasDeleteFailed.value).isFalse()
    }

    @Test
    fun `a deletion passes the calls it was given, and outlives the tab`() = runTest {
        val isStored = CompletableDeferred<Unit>()
        val deleted = mutableListOf<List<EventId>>()
        val history = FakeSpiralCallHistory(deleteResult = {
            isStored.await()
            deleted += it
            Result.success(Unit)
        })
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        model.delete(listOf(EventId("\$a"), EventId("\$b")))
        runCurrent()
        model.setVisible(false)
        isStored.complete(Unit)
        settle()
        assertThat(deleted).containsExactly(listOf(EventId("\$a"), EventId("\$b")))
        assertThat(model.hasDeleteFailed.value).isFalse()
    }

    @Test
    fun `a row has Rust's name, one read late too, and a picture the room list doesn't have from the chat`() = runTest {
        val client = aClient(aRoomSummary(roomId = A_ROOM_ID, name = "Empty room", isDirect = true))
        client.givenGetRoomResult(A_ROOM_ID, FakeBaseRoom(roomId = A_ROOM_ID, userAvatarUrlResult = { Result.success("mxc://server/olena") }))
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(aSpiralCallRow(aSpiralCallRecord(), name = "Olena")) })
        val model = aCallHistoryModel(history, client)
        model.setVisible(true)
        settle()
        fun row() = model.list.value!!.rows.single()
        assertThat(row().name).isEqualTo("Olena")
        assertThat(row().avatar.url).isEqualTo("mxc://server/olena")
        history.subscriptions.single().state.value = aSpiralCallHistoryState(aSpiralCallRow(aSpiralCallRecord(), name = "Olena Koval"))
        settle()
        assertThat(row().name).isEqualTo("Olena Koval")
    }

    @Test
    fun `the room list's picture of a person is taken as it is, and an empty chat's title from Chats`() = runTest {
        val hero = MatrixUser(A_USER_ID_2, "Olena Koval", "mxc://server/olena")
        val empty = aRoomSummary(aRoomInfo(id = A_ROOM_ID_2, name = "Taras (not in chat)", rawName = null, isEmptyChat = true))
        val client = aClient(aRoomSummary(roomId = A_ROOM_ID, name = "Olena Koval", heroes = listOf(hero)), empty)
        val history = FakeSpiralCallHistory(initialState = {
            aSpiralCallHistoryState(
                aSpiralCallRow(aSpiralCallRecord(), name = "Olena Koval"),
                aSpiralCallRow(aSpiralCallRecord("\$2", roomId = A_ROOM_ID_2, isDm = false), name = "Taras"),
            )
        })
        val model = aCallHistoryModel(history, client)
        model.setVisible(true)
        settle()
        val (person, left) = model.list.value!!.rows
        assertThat(person.name).isEqualTo("Olena Koval")
        assertThat(person.avatar.url).isEqualTo("mxc://server/olena")
        assertThat(person.avatar.id).isEqualTo(A_USER_ID_2.value)
        assertThat(left.name).isEqualTo("Taras (not in chat)")
    }

    @Test
    fun `a chat the app doesn't know keeps its row, without a name`() = runTest {
        val history = FakeSpiralCallHistory(
            initialState = { aSpiralCallHistoryState(aSpiralCallRow(aSpiralCallRecord(roomId = RoomId("!gone:server"), isDm = false))) },
        )
        val model = aCallHistoryModel(history)
        model.setVisible(true)
        settle()
        val row = model.list.value!!.rows.single()
        assertThat(row.name).isNull()
        assertThat(row.roomId).isEqualTo(RoomId("!gone:server"))
    }

    @Test
    fun `the times are said anew when the day changes`() = runTest {
        var day = "today"
        val observer = FakeDateTimeObserver()
        val history = FakeSpiralCallHistory(initialState = { aSpiralCallHistoryState(*rows(1)) })
        val model = aCallHistoryModel(history, dateFormatter = FakeDateFormatter { _, _, _ -> day }, dateTimeObserver = observer)
        model.setVisible(true)
        settle()
        assertThat(model.list.value?.rows?.single()?.time).isEqualTo("today")
        day = "yesterday"
        observer.changes.tryEmit(DateTimeObserver.Event.TimeZoneChanged)
        settle()
        assertThat(model.list.value?.rows?.single()?.time).isEqualTo("yesterday")
    }

    @Test
    fun `Rust's rows are neither ordered, grouped, left out nor given another tap here`() = runTest {
        val state: SpiralCallHistoryState = aSpiralCallHistoryState(
            aSpiralCallRow(aSpiralCallRecord("\$old", rangMillis = 1), aSpiralCallRecord("\$new", rangMillis = 9), rowId = EventId("\$row")),
            aSpiralCallRow(aSpiralCallRecord("\$again", call = aSpiralCall(SpiralCall.Outcome.Ended)), tap = SpiralCallTap.OpenChat, canDelete = false),
            aSpiralCallRow(aSpiralCallRecord("\$group", isDm = false), tap = SpiralCallTap.CallBack(SpiralCall.Kind.Video)),
        )
        val model = aCallHistoryModel(FakeSpiralCallHistory(initialState = { state }))
        model.setVisible(true)
        settle()
        val rows = model.list.value!!.rows
        assertThat(rows.map { row -> row.callIds.map { it.value } })
            .containsExactly(listOf("\$old", "\$new"), listOf("\$again"), listOf("\$group"))
            .inOrder()
        assertThat(rows.map { it.id.value }).containsExactly("\$row", "\$again", "\$group").inOrder()
        assertThat(rows.map { it.canDelete }).containsExactly(true, false, true).inOrder()
        assertThat(rows.map { it.tap })
            .containsExactly(SpiralCallTap.CallBack(SpiralCall.Kind.Voice), SpiralCallTap.OpenChat, SpiralCallTap.CallBack(SpiralCall.Kind.Video))
            .inOrder()
        assertThat(rows.first().time).isEqualTo("at 1")
    }
}
