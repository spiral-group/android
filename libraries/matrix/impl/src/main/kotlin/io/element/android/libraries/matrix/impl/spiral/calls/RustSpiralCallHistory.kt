/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistoryState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistorySubscription
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRecord
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRow
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.util.mxCallbackFlow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.SpiralCallHistoryListener
import org.matrix.rustcomponents.sdk.SpiralMissedCallsListener
import timber.log.Timber
import org.matrix.rustcomponents.sdk.SpiralCallCoverage as RustCallCoverage
import org.matrix.rustcomponents.sdk.SpiralCallFilter as RustCallFilter
import org.matrix.rustcomponents.sdk.SpiralCallHistory as RustCallHistory
import org.matrix.rustcomponents.sdk.SpiralCallHistoryState as RustCallHistoryState
import org.matrix.rustcomponents.sdk.SpiralCallHistorySubscription as RustCallHistorySubscription
import org.matrix.rustcomponents.sdk.SpiralCallQuery as RustCallQuery
import org.matrix.rustcomponents.sdk.SpiralCallRecord as RustCallRecord
import org.matrix.rustcomponents.sdk.SpiralCallRow as RustCallRow
import org.matrix.rustcomponents.sdk.SpiralCallTap as RustCallTap

/**
 * Rust's call history of the session's own client. Rust holds that client weakly and clears what it knows once the client is gone, so
 * nothing here keeps a signed-out account's calls; the SDK's objects are let go all the same.
 *
 * The generated records print who called whom in their `toString`: they are mapped at once, and neither they nor an exception's message is
 * ever logged.
 */
internal class RustSpiralCallHistory(
    private val history: RustCallHistory,
    private val dispatcher: CoroutineDispatcher,
) : SpiralCallHistory {
    override fun subscribe(filter: SpiralCallFilter): SpiralCallHistorySubscription = RustSpiralCallHistorySubscription { listener ->
        history.subscribe(
            when (filter) {
                SpiralCallFilter.All -> RustCallFilter.ALL
                SpiralCallFilter.Missed -> RustCallFilter.MISSED
            },
            listener,
        )
    }

    override val unseenMissed: Flow<Int> = mxCallbackFlow {
        history.subscribeToUnseenMissed(
            object : SpiralMissedCallsListener {
                override fun onUpdate(unseen: UInt) {
                    trySend(unseen.toBoundedInt())
                }
            }
        )
    }
        // The newest count is the badge, however late it is read
        .conflate()

    override suspend fun delete(callIds: List<EventId>): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions { history.delete(callIds.map { it.value }) }.mapFailure { it.mapClientException() }
    }

    override suspend fun deletedAmong(calls: List<SpiralCallQuery>): List<EventId> = withContext(dispatcher) {
        runCatchingExceptions {
            history.deletedAmong(calls.map { RustCallQuery(it.callId.value, it.rangMillis?.toRustMs()) }).map(::EventId)
        }
            .onFailure { Timber.w("Which calls were deleted couldn't be asked: %s", it.javaClass.simpleName) }
            .getOrDefault(emptyList())
    }

    /** With the session: a list asked for afterwards stays empty. */
    fun destroy() = history.destroy()
}

/** @param subscribe Rust's; it throws once the session is gone, and the list then never says anything. */
private class RustSpiralCallHistorySubscription(subscribe: (SpiralCallHistoryListener) -> RustCallHistorySubscription) : SpiralCallHistorySubscription {
    private val states = States()
    override val state: StateFlow<SpiralCallHistoryState?> = states.flow.asStateFlow()

    /** Null once it is closed: a destroyed object of the SDK throws when asked. */
    private var subscription: RustCallHistorySubscription? = runCatchingExceptions { subscribe(states) }
        .onFailure { Timber.w("The calls couldn't be listed: %s", it.javaClass.simpleName) }
        .getOrNull()

    @Synchronized
    override fun loadMore() {
        subscription?.loadMore()
    }

    @Synchronized
    override fun setQuery(query: String) {
        subscription?.setQuery(query)
    }

    @Synchronized
    override fun setOnScreen(isOnScreen: Boolean) {
        subscription?.setOnScreen(isOnScreen)
    }

    @Synchronized
    override fun close() {
        states.close()
        subscription?.destroy()
        subscription = null
    }

    /**
     * What Rust is given to tell, on its own threads. It holds only itself, never the subscription: one that did would keep it from ending
     * (`SpiralCallHistoryListener`). One more state may come after the end, and is no news.
     */
    private class States : SpiralCallHistoryListener {
        val flow = MutableStateFlow<SpiralCallHistoryState?>(null)
        private var isClosed = false

        override fun onUpdate(state: RustCallHistoryState) {
            runCatchingExceptions { state.map() }
                .onSuccess { mapped -> synchronized(this) { if (!isClosed) flow.value = mapped } }
                .onFailure { Timber.w("The calls couldn't be read: %s", it.javaClass.simpleName) }
        }

        fun close() = synchronized(this) { isClosed = true }
    }
}

internal fun RustCallHistoryState.map() = SpiralCallHistoryState(
    rows = rows.map { it.map() },
    hasMore = hasMore,
    coverage = when (val coverage = coverage) {
        RustCallCoverage.Loading -> SpiralCallCoverage.Loading
        RustCallCoverage.Filling -> SpiralCallCoverage.Filling
        RustCallCoverage.Resting -> SpiralCallCoverage.Resting
        RustCallCoverage.WaitingForNetwork -> SpiralCallCoverage.WaitingForNetwork
        is RustCallCoverage.Complete -> SpiralCallCoverage.Complete(coverage.sinceTsMillis.toLong())
    },
    unreadCalls = unreadCalls.toBoundedInt(),
    query = query,
)

private fun RustCallRow.map() = SpiralCallRow(
    rowId = EventId(rowId),
    name = name,
    calls = calls.map { it.map() },
    tap = when (val tap = tap) {
        is RustCallTap.CallBack -> SpiralCallTap.CallBack(tap.kind.map())
        RustCallTap.OpenChat -> SpiralCallTap.OpenChat
    },
    canDelete = canDelete,
)

private fun RustCallRecord.map() = SpiralCallRecord(
    callId = EventId(callId),
    roomId = RoomId(roomId),
    rangMillis = rangTsMillis.toLong(),
    call = call.map(),
    callerUserId = UserId(callerUserId),
    isDm = isDm,
    peerUserId = peerUserId?.let(::UserId),
    isAssistantCall = isAssistantCall,
    participantUserIds = participantUserIds.map(::UserId),
    assistantUserIds = assistantUserIds.map(::UserId),
)

private fun UInt.toBoundedInt(): Int = coerceAtMost(Int.MAX_VALUE.toUInt()).toInt()
