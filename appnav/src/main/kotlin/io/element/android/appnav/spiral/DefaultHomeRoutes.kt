/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import io.element.android.libraries.di.SessionScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** A route asked for while the logged-in flow isn't collecting (it is being rebuilt) waits for it; none is lost or opened twice. */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultHomeRoutes : HomeRoutes {
    private val channel = Channel<HomeRoute>(Channel.BUFFERED)

    override val requests: Flow<HomeRoute> = channel.receiveAsFlow()

    override fun open(route: HomeRoute) {
        channel.trySend(route)
    }
}
