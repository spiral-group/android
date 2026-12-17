/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import io.element.android.features.hometabs.api.HomeTab

sealed interface SpiralHomeEvent {
    data class TabClick(val tab: HomeTab) : SpiralHomeEvent
    data object BackToChats : SpiralHomeEvent
    data object ToggleSearch : SpiralHomeEvent

    /** A route from outside: nothing is over the root but the search, if [isSearchOpen]. */
    data class ShowRoot(val isSearchOpen: Boolean) : SpiralHomeEvent
}
