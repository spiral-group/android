/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SpiralCallFilter
import org.matrix.rustcomponents.sdk.SpiralCallHistory
import org.matrix.rustcomponents.sdk.SpiralCallHistoryListener
import org.matrix.rustcomponents.sdk.SpiralCallHistorySubscription
import org.matrix.rustcomponents.sdk.SpiralCallQuery
import org.matrix.rustcomponents.sdk.SpiralMissedCallsListener
import org.matrix.rustcomponents.sdk.TaskHandle

/** Rust's history; [calls] is what was asked of it and of its lists, in order. As the SDK's, it throws once destroyed. */
class FakeFfiSpiralCallHistory(
    private val deleteResult: (List<String>) -> Unit = {},
    private val deletedAmongResult: (List<SpiralCallQuery>) -> List<String> = { emptyList() },
) : SpiralCallHistory(NoHandle) {
    val calls = mutableListOf<String>()
    val listeners = mutableListOf<SpiralCallHistoryListener>()
    val badges = mutableListOf<SpiralMissedCallsListener>()
    private var isDestroyed = false

    override fun subscribe(filter: SpiralCallFilter, listener: SpiralCallHistoryListener): SpiralCallHistorySubscription {
        check(!isDestroyed)
        calls += "subscribe $filter"
        listeners += listener
        return FakeFfiSpiralCallHistorySubscription(calls)
    }

    override fun subscribeToUnseenMissed(listener: SpiralMissedCallsListener): TaskHandle {
        check(!isDestroyed)
        calls += "badge"
        badges += listener
        return FakeFfiTaskHandle(cancelResult = { calls += "badge cancelled" })
    }

    override suspend fun delete(callIds: List<String>) = deleteResult(callIds)

    override suspend fun deletedAmong(calls: List<SpiralCallQuery>): List<String> = deletedAmongResult(calls)

    override fun destroy() {
        isDestroyed = true
        calls += "destroy"
    }
}

private class FakeFfiSpiralCallHistorySubscription(private val calls: MutableList<String>) : SpiralCallHistorySubscription(NoHandle) {
    private var isDestroyed = false

    override fun loadMore() = ask("more")

    override fun setQuery(query: String) = ask("query «$query»")

    override fun setOnScreen(isOnScreen: Boolean) = ask("on screen $isOnScreen")

    override fun destroy() {
        ask("list destroyed")
        isDestroyed = true
    }

    private fun ask(what: String) {
        check(!isDestroyed)
        calls += what
    }
}
