/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogTemplate
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogTemplateFetch
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogTemplateFiles
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem

/**
 * A template's files from the catalogue's base (I7 § 2.2, § 2.3; iOS `SpiralAppCatalog.files(of:)`, `.source(of:)`): the module checked
 * against the index's digest by the store, the manifest and the source as fetched, as iOS takes them.
 */
@ContributesBinding(AppScope::class)
class DefaultSpiralCatalogTemplateFiles(private val store: DefaultSpiralCatalogStore) : SpiralCatalogTemplateFiles {
    override suspend fun files(item: SpiralCatalogItem): SpiralCatalogTemplateFetch {
        val module = when (val fetched = store.moduleFile(item)) {
            is CatalogFile.Fetched -> fetched.bytes
            CatalogFile.Unavailable -> return SpiralCatalogTemplateFetch.Unavailable
            CatalogFile.TooLarge -> return SpiralCatalogTemplateFetch.TooLarge
            CatalogFile.Unusable -> return SpiralCatalogTemplateFetch.Unusable
        }
        val manifest = when (val fetched = store.fetchedFile(item.manifest)) {
            is CatalogFile.Fetched -> fetched.bytes
            CatalogFile.Unavailable -> return SpiralCatalogTemplateFetch.Unavailable
            CatalogFile.TooLarge -> return SpiralCatalogTemplateFetch.TooLarge
            CatalogFile.Unusable -> return SpiralCatalogTemplateFetch.Unusable
        }
        return SpiralCatalogTemplateFetch.Fetched(SpiralCatalogTemplate(manifestJson = manifest.decodeToString(), module = module.decodeToString()))
    }

    override suspend fun source(item: SpiralCatalogItem): String? = store.file(item.source)?.decodeToString()
}
