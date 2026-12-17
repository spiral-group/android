/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spacefilters

import androidx.compose.runtime.Composable
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.Presenter

/**
 * Spaces are hidden in Spiral, so the rooms cannot be filtered by them.
 */
@Inject
class SpiralSpaceFiltersPresenter : Presenter<SpaceFiltersState> {
    @Composable
    override fun present(): SpaceFiltersState = SpaceFiltersState.Disabled
}
