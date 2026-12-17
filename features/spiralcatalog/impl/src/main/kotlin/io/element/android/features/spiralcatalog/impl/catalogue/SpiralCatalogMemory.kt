/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad

/**
 * What the catalogue read for this open, held by its node for as long as the catalogue's flow lives (I7 § 1.3): a template's page pushed
 * over it takes the catalogue's screen away, and Back comes back to the same shelves, read once, with no skeleton and no second fetch.
 * The search, the chip and every scroll position are the screen's saved state, which the flow keeps for its pages.
 */
class SpiralCatalogMemory {
    /** The read for [loadedAttempt]; none while it is on its way. */
    var load by mutableStateOf<SpiralCatalogLoad?>(null)

    /** Each Retry is a new attempt. */
    var attempt by mutableIntStateOf(0)

    /** The attempt [load] answers; a read cut short by the screen going away is made again when it comes back. */
    var loadedAttempt = -1

    /** Unknown until read. */
    var isIntroductionSeen by mutableStateOf<Boolean?>(null)
}
