/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** The tab the person is on. It belongs to the session, so that a link or a notification can choose it. */
interface HomeTabSelector {
    val selected: StateFlow<HomeTab>

    /** The selected tab was tapped again: scroll its root to the top. */
    val reselected: SharedFlow<HomeTab>

    /**
     * The routes from outside: Home shows the root of its tabs, without what it has over them. A request waits for Home, and only
     * the latest one counts. Home collects it, and nobody else.
     */
    val rootRequests: Flow<HomeRootRequest>

    /** Ignored when this build has no such tab. */
    fun select(tab: HomeTab)

    /** The person tapped [tab]: selects it, or asks its root to scroll to the top when it is selected already. */
    fun onTabClick(tab: HomeTab)

    /** A route from outside: selects [tab] and asks Home for its root, with Chats' search open or closed. */
    fun showRoot(tab: HomeTab, isSearchOpen: Boolean = false)
}

/**
 * The root of the tabs, for a route from outside.
 *
 * @property isSearchOpen whether Chats' search is open over the root. One that is open already keeps its text.
 */
data class HomeRootRequest(val isSearchOpen: Boolean)
