/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.test

import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Each route asked for is in [opened]. */
class FakeHomeRoutes : HomeRoutes {
    val opened = mutableListOf<HomeRoute>()

    override val requests: Flow<HomeRoute> = emptyFlow()

    override fun open(route: HomeRoute) {
        opened += route
    }
}
