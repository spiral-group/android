/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A template's still for its card: none until it comes, and none for good when it can't be fetched or isn't the index's (a grey card). */
fun interface CatalogStills {
    suspend fun load(item: SpiralCatalogItem): ImageBitmap?
}

/** None in previews and tests: every card is the grey placeholder there. */
@Suppress("CompositionLocalAllowlist") // Set once by the catalogue's node; a parameter would run through every card, shelf, slider and fan
val LocalCatalogStills = staticCompositionLocalOf { CatalogStills { null } }

/** [item]'s still, from [LocalCatalogStills]. */
@Composable
fun rememberCatalogStill(item: SpiralCatalogItem): ImageBitmap? {
    val stills = LocalCatalogStills.current
    val still by produceState<ImageBitmap?>(null, stills, item.id, item.still) { value = stills.load(item) }
    return still
}

/** The stills of one catalogue open, fetched through [store] (digests checked there) and decoded once, a few dozen kept in memory. */
class StoreCatalogStills(private val store: SpiralCatalogStore) : CatalogStills {
    private val decoded = LruCache<String, ImageBitmap>(MAX_KEPT)

    override suspend fun load(item: SpiralCatalogItem): ImageBitmap? {
        val key = item.still?.path ?: return null
        decoded.get(key)?.let { return it }
        val bytes = store.still(item) ?: return null
        val image = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() } ?: return null
        decoded.put(key, image)
        return image
    }

    private companion object {
        const val MAX_KEPT = 64
    }
}
