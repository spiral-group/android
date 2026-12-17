/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.api

import kotlinx.coroutines.flow.Flow

/**
 * A screen outside Home, as a chat's details, asks for one of Home's routes; the logged-in flow opens it over what is on screen, so that
 * Back comes back there. One per session.
 */
interface HomeRoutes {
    /** The routes asked for, each once, for the logged-in flow. */
    val requests: Flow<HomeRoute>

    fun open(route: HomeRoute)
}
