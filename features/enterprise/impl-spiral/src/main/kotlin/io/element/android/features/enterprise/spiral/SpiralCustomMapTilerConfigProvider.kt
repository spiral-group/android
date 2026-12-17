/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.enterprise.api.remoteconfig.CustomMapTilerConfigProvider
import io.element.android.features.enterprise.api.remoteconfig.MapTilerConfig
import io.element.android.libraries.di.SessionScope

/**
 * No maps: without a configuration upstream hides everything about location.
 */
@ContributesBinding(SessionScope::class)
class SpiralCustomMapTilerConfigProvider : CustomMapTilerConfigProvider {
    override suspend fun get(): Result<MapTilerConfig?> = Result.success(null)
}
