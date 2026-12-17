/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.test

import io.element.android.features.hometabs.api.HomeRootRequest
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabSelector
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

class FakeHomeTabSelector(
    initialTab: HomeTab = HomeTab.Chats,
    private val selectResult: (HomeTab) -> Unit = {},
    private val showRootResult: (HomeTab, Boolean) -> Unit = { _, _ -> },
) : HomeTabSelector {
    override val selected = MutableStateFlow(initialTab)

    override val reselected = MutableSharedFlow<HomeTab>(extraBufferCapacity = 1)

    private val rootRequestsChannel = Channel<HomeRootRequest>(Channel.CONFLATED)
    override val rootRequests: Flow<HomeRootRequest> = rootRequestsChannel.receiveAsFlow()

    override fun select(tab: HomeTab) {
        selectResult(tab)
        selected.value = tab
    }

    override fun onTabClick(tab: HomeTab) {
        if (tab == selected.value) {
            reselected.tryEmit(tab)
        } else {
            select(tab)
        }
    }

    override fun showRoot(tab: HomeTab, isSearchOpen: Boolean) {
        showRootResult(tab, isSearchOpen)
        select(tab)
        rootRequestsChannel.trySend(HomeRootRequest(isSearchOpen))
    }
}
