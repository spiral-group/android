/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.permissions.api.localnetwork.LocalNetworkPermissionAdvisor
import io.element.android.libraries.permissions.impl.localnetwork.DefaultLocalNetworkPermissionAdvisor

/**
 * Never asks for the local network: Spiral's server is not on one, and the permission is not in the manifest.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultLocalNetworkPermissionAdvisor::class])
class SpiralLocalNetworkPermissionAdvisor : LocalNetworkPermissionAdvisor {
    override suspend fun shouldRequestPermissionFor(homeserverUrl: String) = false
}
