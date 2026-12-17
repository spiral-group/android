/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.test

import io.element.android.features.spiralcatalog.api.SpiralCatalogTitles

/** Titles by app id, as P4's lookup would answer them; none kept by default. */
class FakeSpiralCatalogTitles(
    private val titles: Map<String, String> = emptyMap(),
) : SpiralCatalogTitles {
    val kept = mutableListOf<String>()

    override suspend fun keep(titlesJson: String) {
        kept += titlesJson
    }

    override suspend fun title(appId: String): String? = titles[appId]
}
