/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.features.callstab.impl.list.CallHistoryModel
import io.element.android.features.callstab.impl.list.CallNames
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.list.DeletedRedials
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.features.spiralcall.api.CallRedials
import io.element.android.features.spiralcall.api.CallsHere
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.spiralconnection.SyncConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The Calls tab of Home (1.0.5, concept A). The calls, their rows and what counts as new are Rust's ([SpiralCallHistory]).
 *
 * [SpiralCallHistory]: io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
 */
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class)
class CallsHomeTab(
    private val client: MatrixClient,
    private val dateFormatter: DateFormatter,
    private val dateTimeObserver: DateTimeObserver,
    private val syncConnection: SyncConnection,
    private val dispatchers: CoroutineDispatchers,
    private val callEntryPoint: ElementCallEntryPoint,
    private val lockScreenService: LockScreenService,
    private val redials: CallRedials,
    private val callsHere: CallsHere,
    contactsParts: Set<CallsContactsPart>,
) : HomeTabContribution {
    private val history = client.spiral.callHistory
    private val contactsPart = contactsParts.singleOrNull()

    /** Here and not saved, as the person's words are in it; the next Home, of a turned phone for one, goes on with it. */
    private val search = CallsSearch()

    override val tab = HomeTab.Calls
    override val isAvailable = history != null
    override val badgeCount: Flow<Int> = history?.unseenMissed ?: flowOf(0)
    override val fab: HomeTabFab? = null

    /** One per Home: its list stays while other tabs show, and ends with it. */
    private val homeModel = MutableStateFlow<CallHistoryModel?>(null)

    override fun onHomeBuilt(homeScope: CoroutineScope) {
        val history = history ?: return
        homeModel.value = CallHistoryModel(
            homeScope = homeScope,
            history = history,
            names = CallNames(client),
            dateFormatter = dateFormatter,
            dateTimeObserver = dateTimeObserver,
            dispatchers = dispatchers,
            lockScreenService = lockScreenService,
            onListChanged = DeletedRedials(client.sessionId, history, redials)::forget,
        )
    }

    @Composable
    override fun Render(scope: HomeTabScope, modifier: Modifier) {
        val current by homeModel.collectAsState()
        val model = current ?: return
        val presenter = remember(model) { CallsTabPresenter(model, search, contactsPart, syncConnection) }
        CallsTabView(
            state = presenter.present(),
            scope = scope,
            onCallBack = ::callBack,
            onOpenRunningCall = { row ->
                // A start in the chat of the call this phone is in is a return to it, or a swap to the held one
                if (callsHere.isIn(client.sessionId, row.roomId)) callBack(row, row.call.kind) else scope.openChat(row)
            },
            onOpenChat = { row -> scope.openChat(row) },
            modifier = modifier,
        )
    }

    private fun HomeTabScope.openChat(row: CallRowState) = open(HomeRoute.Chat(row.roomId, row.newestCallId))

    /** As Call in the chat: the call's screen has the microphone's question, the refusals and «Call anyway». */
    private fun callBack(row: CallRowState, kind: SpiralCall.Kind) {
        callEntryPoint.startCall(CallData(client.sessionId, row.roomId, isAudioCall = kind == SpiralCall.Kind.Voice))
    }
}
