/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralconnection

import dev.zacsweers.metro.Inject
import io.element.android.features.networkmonitor.api.NetworkMonitor
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.sync.SyncService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.withIndex
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long the server must be out of reach before a screen says «Connecting…», so a short blip doesn't flash it. */
internal val UNREACHABLE_GRACE: Duration = 1.seconds

/**
 * Whether the screens that name themselves say «Connecting…» (operator, 2026-12-12, as on iOS's `isConnectingPublisher`, and as in
 * Telegram): the room header in place of its status line, the chats' title in place of «Chats». It is the one source for both, so they
 * never disagree; Element's offline banner and syncing indicator over the bar are gone in its favour.
 *
 * True while sync isn't live. That is the SDK's sync indicator, which comes on after its own second of a sync setting up or failing,
 * or the server out of reach for a second: the device without a network, or the sync service gone offline. A screen opened out of
 * reach says so at once, so no stale «online» shows first; it goes as soon as sync is live again. It never starts as connecting by
 * default.
 */
@Inject
class SyncConnection(
    private val syncService: SyncService,
    private val roomListService: RoomListService,
    private val networkMonitor: NetworkMonitor,
) {
    /** What a screen says on its first frame. */
    fun isConnectingNow(): Boolean = roomListService.syncIndicator.value == RoomListService.SyncIndicator.Show ||
        isUnreachable(syncService.isOnline.value, networkMonitor.connectivity.value)

    /** Its changes, from what it is now: on with the indicator at once, on when out of reach after [UNREACHABLE_GRACE], off at once. */
    fun isConnecting(): Flow<Boolean> {
        val isIndicatorShown = roomListService.syncIndicator.map { it == RoomListService.SyncIndicator.Show }
        val isUnreachable = combine(syncService.isOnline, networkMonitor.connectivity, ::isUnreachable).afterGrace(UNREACHABLE_GRACE)
        return combine(isIndicatorShown, isUnreachable) { shown, unreachable -> shown || unreachable }.distinctUntilChanged()
    }

    private fun isUnreachable(isOnline: Boolean, network: NetworkStatus) = !isOnline || network == NetworkStatus.Disconnected
}

/** The first value as it is; a later `true` only once it has held for [grace]; `false` at once. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<Boolean>.afterGrace(grace: Duration): Flow<Boolean> = distinctUntilChanged()
    .withIndex()
    .transformLatest { (index, isOn) ->
        if (isOn && index > 0) delay(grace)
        emit(isOn)
    }
