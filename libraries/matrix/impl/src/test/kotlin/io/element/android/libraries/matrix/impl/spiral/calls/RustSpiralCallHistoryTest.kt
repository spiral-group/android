/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistoryState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRecord
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRow
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSpiralCallHistory
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.SpiralCallDirection
import org.matrix.rustcomponents.sdk.SpiralCallHistoryListener
import org.matrix.rustcomponents.sdk.SpiralCallKind
import org.matrix.rustcomponents.sdk.SpiralCallOutcome
import timber.log.Timber
import java.lang.ref.WeakReference
import org.matrix.rustcomponents.sdk.SpiralCall as RustCall
import org.matrix.rustcomponents.sdk.SpiralCallCoverage as RustCoverage
import org.matrix.rustcomponents.sdk.SpiralCallHistoryState as RustState
import org.matrix.rustcomponents.sdk.SpiralCallQuery as RustQuery
import org.matrix.rustcomponents.sdk.SpiralCallRecord as RustRecord
import org.matrix.rustcomponents.sdk.SpiralCallRow as RustRow
import org.matrix.rustcomponents.sdk.SpiralCallTap as RustTap

@OptIn(ExperimentalCoroutinesApi::class)
class RustSpiralCallHistoryTest {
    private val ffi = FakeFfiSpiralCallHistory(deletedAmongResult = { asked ->
        queries += asked
        asked.map { it.callId }.take(1)
    })
    private val queries = mutableListOf<RustQuery>()

    private fun TestScope.history(ffi: FakeFfiSpiralCallHistory = this@RustSpiralCallHistoryTest.ffi) =
        RustSpiralCallHistory(ffi, testCoroutineDispatchers().io)

    @Test
    fun `a state comes back field for field, each in its own place`() = runTest {
        val list = history().subscribe(SpiralCallFilter.All)
        assertThat(list.state.value).isNull()
        val direct = aRustRecord("$2")
        val group = aRustRecord("$1").copy(
            isDm = false,
            peerUserId = null,
            isAssistantCall = true,
            call = RustCall(SpiralCallOutcome.Ringing, SpiralCallKind.VIDEO, SpiralCallDirection.INCOMING, isMissed = false, ringsUntilTsMillis = 9u),
        )
        ffi.listeners.single().onUpdate(
            RustState(
                rows = listOf(
                    RustRow("$1", "Olena", listOf(direct, group), RustTap.CallBack(SpiralCallKind.VIDEO), canDelete = true),
                    RustRow("$0", null, listOf(group), RustTap.OpenChat, canDelete = false),
                ),
                hasMore = true,
                coverage = RustCoverage.Complete(sinceTsMillis = 77u),
                unreadCalls = 4u,
                query = "ole",
            )
        )
        val first = SpiralCallRecord(
            callId = EventId("$2"),
            roomId = RoomId("!room:server"),
            rangMillis = 1_000,
            call = SpiralCall(SpiralCall.Outcome.Answered(89), SpiralCall.Kind.Voice, SpiralCall.Direction.Outgoing, isMissed = false, ringsUntilMillis = null),
            callerUserId = UserId("@me:server"),
            isDm = true,
            peerUserId = UserId("@olena:server"),
            isAssistantCall = false,
            participantUserIds = listOf(UserId("@me:server"), UserId("@olena:server")),
            assistantUserIds = listOf(UserId("@assistant:server")),
        )
        val second = first.copy(
            callId = EventId("$1"),
            isDm = false,
            peerUserId = null,
            isAssistantCall = true,
            call = SpiralCall(SpiralCall.Outcome.Ringing, SpiralCall.Kind.Video, SpiralCall.Direction.Incoming, isMissed = false, ringsUntilMillis = 9),
        )
        assertThat(list.state.value).isEqualTo(
            SpiralCallHistoryState(
                rows = listOf(
                    SpiralCallRow(EventId("$1"), "Olena", listOf(first, second), SpiralCallTap.CallBack(SpiralCall.Kind.Video), canDelete = true),
                    SpiralCallRow(EventId("$0"), null, listOf(second), SpiralCallTap.OpenChat, canDelete = false),
                ),
                hasMore = true,
                coverage = SpiralCallCoverage.Complete(sinceMillis = 77),
                unreadCalls = 4,
                query = "ole",
            )
        )
    }

    @Test
    fun `every coverage is its own, with the calls that can't be read`() {
        val coverages = mapOf(
            RustCoverage.Loading to SpiralCallCoverage.Loading,
            RustCoverage.Filling to SpiralCallCoverage.Filling,
            RustCoverage.Resting to SpiralCallCoverage.Resting,
            RustCoverage.WaitingForNetwork to SpiralCallCoverage.WaitingForNetwork,
        )
        coverages.forEach { (rust, ours) ->
            assertThat(RustState(emptyList(), hasMore = true, rust, unreadCalls = 2u, query = "").map())
                .isEqualTo(SpiralCallHistoryState(emptyList(), hasMore = true, ours, unreadCalls = 2, query = ""))
        }
    }

    @Test
    fun `closing a list destroys it once, a late state is no news, and nothing is asked of it afterwards`() = runTest {
        val list = history().subscribe(SpiralCallFilter.Missed)
        ffi.listeners.single().onUpdate(aRustState(rows = 1))
        list.setOnScreen(true)
        list.loadMore()
        list.setQuery("ole")
        list.close()
        ffi.listeners.single().onUpdate(aRustState(rows = 2))
        assertThat(list.state.value!!.rows).hasSize(1)
        list.close()
        list.setOnScreen(false)
        list.loadMore()
        list.setQuery("olen")
        assertThat(ffi.calls).containsExactly("subscribe MISSED", "on screen true", "more", "query «ole»", "list destroyed").inOrder()
    }

    /** Rust holds the listener: one that held the list, or what holds that, would keep it from ever being let go. */
    @Test
    fun `the listener holds nobody`() = runTest {
        // Made and dropped in a function of its own, so that no local of this one keeps it
        val (dropped, listener) = droppedList(history())
        repeat(GC_TRIES) {
            if (dropped.get() == null) return@repeat
            System.gc()
            Thread.sleep(GC_PAUSE_MS)
        }
        assertThat(dropped.get()).isNull()
        listener.onUpdate(aRustState(rows = 1))
    }

    private fun droppedList(history: RustSpiralCallHistory): Pair<WeakReference<*>, SpiralCallHistoryListener> =
        WeakReference(history.subscribe(SpiralCallFilter.All)) to ffi.listeners.single()

    @Test
    fun `the badge is Rust's count, and its handle goes with whoever counts`() = runTest {
        history().unseenMissed.test {
            runCurrent()
            ffi.badges.single().onUpdate(3u)
            assertThat(awaitItem()).isEqualTo(3)
            ffi.badges.single().onUpdate(0u)
            assertThat(awaitItem()).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertThat(ffi.calls).containsExactly("badge", "badge cancelled").inOrder()
        // One more after the end
        ffi.badges.single().onUpdate(5u)
    }

    @Test
    fun `a deletion that couldn't be kept fails, and what was deleted is asked with the time where it is known`() = runTest {
        val deleted = mutableListOf<List<String>>()
        val kept = history(FakeFfiSpiralCallHistory(deleteResult = { deleted += it }))
        assertThat(kept.delete(listOf(EventId("$1"), EventId("$2"))).isSuccess).isTrue()
        assertThat(deleted).containsExactly(listOf("$1", "$2"))
        assertThat(history(FakeFfiSpiralCallHistory(deleteResult = { throw AN_EXCEPTION })).delete(listOf(EventId("$1"))).isFailure).isTrue()

        val asked = listOf(SpiralCallQuery(EventId("$1"), rangMillis = 5), SpiralCallQuery(EventId("$2"), rangMillis = null))
        assertThat(history().deletedAmong(asked)).containsExactly(EventId("$1"))
        assertThat(queries).containsExactly(RustQuery("$1", 5u), RustQuery("$2", null)).inOrder()
        assertThat(history(FakeFfiSpiralCallHistory(deletedAmongResult = { throw AN_EXCEPTION })).deletedAmong(asked)).isEmpty()
    }

    @Test
    fun `after the session a list stays empty, and nothing of a call is ever logged`() = runTest {
        val logged = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                logged += "$message $t"
            }
        }
        Timber.plant(tree)
        try {
            val history = history()
            val open = history.subscribe(SpiralCallFilter.All)
            // A room ID that is none: Rust gives no such one
            ffi.listeners.single().onUpdate(
                aRustState(rows = 1).let { state -> state.copy(rows = state.rows.map { it.copy(rowId = "@olena:server") }) }
            )
            assertThat(open.state.value).isNull()
            history.destroy()
            val list = history.subscribe(SpiralCallFilter.All)
            list.setOnScreen(true)
            assertThat(list.state.value).isNull()
            list.close()
            open.close()
            assertThat(ffi.calls).containsExactly("subscribe ALL", "destroy", "list destroyed").inOrder()
            assertThat(logged).isNotEmpty()
            assertThat(logged.filter { "olena" in it || "server" in it }).isEmpty()
        } finally {
            Timber.uproot(tree)
        }
    }

    private fun aRustState(rows: Int) = RustState(
        rows = List(rows) { RustRow("$$it", "Olena", listOf(aRustRecord("$$it")), RustTap.OpenChat, canDelete = true) },
        hasMore = false,
        coverage = RustCoverage.Filling,
        unreadCalls = 0u,
        query = "olena",
    )

    private fun aRustRecord(callId: String) = RustRecord(
        callId = callId,
        roomId = "!room:server",
        rangTsMillis = 1_000u,
        call = RustCall(SpiralCallOutcome.Answered(89u), SpiralCallKind.VOICE, SpiralCallDirection.OUTGOING, isMissed = false, ringsUntilTsMillis = null),
        callerUserId = "@me:server",
        isDm = true,
        peerUserId = "@olena:server",
        isAssistantCall = false,
        participantUserIds = listOf("@me:server", "@olena:server"),
        assistantUserIds = listOf("@assistant:server"),
    )
}

private const val GC_TRIES = 50
private const val GC_PAUSE_MS = 20L
