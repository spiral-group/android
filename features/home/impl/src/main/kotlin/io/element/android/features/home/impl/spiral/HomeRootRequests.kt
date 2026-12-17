/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import io.element.android.features.hometabs.api.HomeTabSelector
import kotlinx.coroutines.flow.StateFlow

/**
 * Answers the routes from outside for as long as Home lives.
 *
 * @param state what the presenter tells.
 * @param popToRoot leaves what Home has over its tabs.
 */
internal suspend fun HomeTabSelector.handleRootRequests(
    state: StateFlow<SpiralHomeState>,
    popToRoot: () -> Unit,
) {
    rootRequests.collect { request ->
        popToRoot()
        state.value.eventSink(SpiralHomeEvent.ShowRoot(request.isSearchOpen))
    }
}
