/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.calls

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistoryState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistorySubscription
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRecord
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRow
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.flow.MutableStateFlow

/** What each subscription lists is the test's to say, with [FakeSpiralCallHistorySubscription.state]. No rule of Rust's is copied here. */
class FakeSpiralCallHistory(
    private val initialState: (SpiralCallFilter) -> SpiralCallHistoryState? = { null },
    var deleteResult: suspend (List<EventId>) -> Result<Unit> = { lambdaError() },
    private val deletedAmongResult: suspend (List<SpiralCallQuery>) -> List<EventId> = { lambdaError() },
) : SpiralCallHistory {
    val subscriptions = mutableListOf<FakeSpiralCallHistorySubscription>()

    /** What was asked of the subscriptions, in order: «0 on», «1 on», «0 closed», «1 more», «1 query «ole»». */
    val calls = mutableListOf<String>()

    override fun subscribe(filter: SpiralCallFilter): FakeSpiralCallHistorySubscription {
        val number = subscriptions.size
        return FakeSpiralCallHistorySubscription(filter, initialState(filter)) { calls += "$number $it" }.also { subscriptions += it }
    }

    override val unseenMissed = MutableStateFlow(0)

    override suspend fun delete(callIds: List<EventId>): Result<Unit> = deleteResult(callIds)

    override suspend fun deletedAmong(calls: List<SpiralCallQuery>): List<EventId> = deletedAmongResult(calls)
}

class FakeSpiralCallHistorySubscription(
    val filter: SpiralCallFilter,
    initialState: SpiralCallHistoryState?,
    private val onCall: (String) -> Unit,
) : SpiralCallHistorySubscription {
    override val state = MutableStateFlow(initialState)

    override fun loadMore() = onCall("more")

    override fun setQuery(query: String) = onCall("query «$query»")

    override fun setOnScreen(isOnScreen: Boolean) = onCall(if (isOnScreen) "on" else "off")

    override fun close() = onCall("closed")
}

fun aSpiralCallHistoryState(
    vararg rows: SpiralCallRow,
    hasMore: Boolean = false,
    coverage: SpiralCallCoverage = SpiralCallCoverage.Complete(sinceMillis = 0),
    unreadCalls: Int = 0,
    query: String = "",
) = SpiralCallHistoryState(rows.toList(), hasMore, coverage, unreadCalls, query)

fun aSpiralCallRow(
    vararg calls: SpiralCallRecord,
    rowId: EventId = calls.last().callId,
    tap: SpiralCallTap = calls.first().let { if (it.isDm) SpiralCallTap.CallBack(it.call.kind) else SpiralCallTap.OpenChat },
    canDelete: Boolean = true,
    name: String? = null,
) = SpiralCallRow(rowId, name, calls.toList(), tap, canDelete)

/** A direct chat's incoming voice call that was missed, unless told otherwise. */
fun aSpiralCallRecord(
    callId: String = "\$call",
    roomId: RoomId = A_ROOM_ID,
    rangMillis: Long = 0,
    call: SpiralCall = aSpiralCall(),
    callerUserId: UserId = if (call.direction == SpiralCall.Direction.Outgoing) A_SESSION_ID else A_USER_ID_2,
    isDm: Boolean = true,
    peerUserId: UserId? = A_USER_ID_2.takeIf { isDm },
    isAssistantCall: Boolean = false,
    participantUserIds: List<UserId> = emptyList(),
    assistantUserIds: List<UserId> = emptyList(),
) = SpiralCallRecord(
    callId = EventId(callId),
    roomId = roomId,
    rangMillis = rangMillis,
    call = call,
    callerUserId = callerUserId,
    isDm = isDm,
    peerUserId = peerUserId,
    isAssistantCall = isAssistantCall,
    participantUserIds = participantUserIds,
    assistantUserIds = assistantUserIds,
)

fun aSpiralCall(
    outcome: SpiralCall.Outcome = SpiralCall.Outcome.Missed,
    kind: SpiralCall.Kind = SpiralCall.Kind.Voice,
    direction: SpiralCall.Direction = SpiralCall.Direction.Incoming,
    isMissed: Boolean = outcome == SpiralCall.Outcome.Missed,
    ringsUntilMillis: Long? = null,
) = SpiralCall(outcome, kind, direction, isMissed, ringsUntilMillis)
