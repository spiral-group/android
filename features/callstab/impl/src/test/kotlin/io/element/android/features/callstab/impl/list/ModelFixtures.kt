/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.features.spiralcall.api.CallRedials
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.time.Duration.Companion.seconds

internal fun aClient(vararg rooms: RoomSummary, history: SpiralCallHistory? = null) = FakeMatrixClient(
    roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = MutableStateFlow(rooms.toList()))),
    spiral = FakeSpiralClient(callHistory = history),
)

/** Home's scope is a test's background one, which `advanceUntilIdle` doesn't wait for. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.settle() {
    advanceTimeBy(2.seconds)
    runCurrent()
}

internal fun TestScope.aCallHistoryModel(
    history: SpiralCallHistory,
    client: MatrixClient = aClient(),
    homeScope: CoroutineScope = backgroundScope,
    dateFormatter: DateFormatter = FakeDateFormatter { timestamp, _, _ -> "at $timestamp" },
    dateTimeObserver: DateTimeObserver = FakeDateTimeObserver(),
    lockScreenService: LockScreenService = anUnlockedApp(),
    dispatchers: CoroutineDispatchers = testCoroutineDispatchers(),
    onListChanged: suspend () -> Unit = {},
) = CallHistoryModel(homeScope, history, CallNames(client), dateFormatter, dateTimeObserver, dispatchers, lockScreenService, onListChanged)

internal fun anUnlockedApp() = FakeLockScreenService().apply { setLockState(LockScreenLockState.Unlocked) }

/** The redials kept of each account's calls. */
internal class FakeCallRedials(vararg kept: Pair<SessionId, SpiralCallQuery>) : CallRedials {
    val kept = kept.toMutableList()

    override suspend fun callsOf(sessionId: SessionId): List<SpiralCallQuery> = kept.filter { it.first == sessionId }.map { it.second }

    override suspend fun forget(sessionId: SessionId, callIds: Set<EventId>) {
        kept.removeAll { it.first == sessionId && it.second.callId in callIds }
    }
}
