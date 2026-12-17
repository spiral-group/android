/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalog
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem

/**
 * The catalogue's files (I7 § 2.2): `index.json` fetched without a session and read through P4, then each template's still and module,
 * each checked against its digest by P4 before it is used. The fetch, the status and the cache are the app's; nothing about the files is.
 */
interface SpiralCatalogStore {
    /** `index.json`, fetched and read in the app's languages. Each read keeps its titles for the chat's cards. */
    suspend fun load(): SpiralCatalogLoad

    /** [item]'s still, or none: not fetched, or not the one the index describes. None shows the grey placeholder. */
    suspend fun still(item: SpiralCatalogItem): ByteArray?

    /** [item]'s module, or none: not fetched, or not the one the index describes. None keeps Send off. */
    suspend fun module(item: SpiralCatalogItem): ByteArray?
}

sealed interface SpiralCatalogLoad {
    data class Loaded(val catalog: SpiralCatalog) : SpiralCatalogLoad

    /** The index's format is newer than this build reads. */
    data object NeedsUpdate : SpiralCatalogLoad

    /** No answer, a status that isn't 2xx, or an index that can't be read. */
    data object Failed : SpiralCatalogLoad
}

/** The app's languages, in the reader's order, as P4 is given them (I7 § 2.2 step 2). Rust reads `uk-UA` as `uk`; the app doesn't. */
fun interface SpiralAppLanguages {
    fun current(): List<String>
}
