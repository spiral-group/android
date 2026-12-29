/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.hometabs.api.HomeRootRequest
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabSelector
import io.element.android.libraries.di.SessionScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultHomeTabSelector(
    // Lazy, so that a tab can ask for the selector
    contributions: Lazy<Set<HomeTabContribution>>,
) : HomeTabSelector {
    private val tabs by lazy { contributions.value.filter { it.isAvailable }.mapTo(mutableSetOf(HomeTab.Chats)) { it.tab } }

    private val _selected = MutableStateFlow(HomeTab.Chats)
    override val selected: StateFlow<HomeTab> = _selected

    private val _reselected = MutableSharedFlow<HomeTab>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val reselected: SharedFlow<HomeTab> = _reselected

    private val _rootRequests = Channel<HomeRootRequest>(Channel.CONFLATED)
    override val rootRequests: Flow<HomeRootRequest> = _rootRequests.receiveAsFlow()

    override fun select(tab: HomeTab) {
        if (tab in tabs) {
            _selected.value = tab
        }
    }

    override fun onTabClick(tab: HomeTab) {
        if (tab == _selected.value) {
            _reselected.tryEmit(tab)
        } else {
            select(tab)
        }
    }

    override fun showRoot(tab: HomeTab, isSearchOpen: Boolean) {
        select(tab)
        _rootRequests.trySend(HomeRootRequest(isSearchOpen))
    }
}
