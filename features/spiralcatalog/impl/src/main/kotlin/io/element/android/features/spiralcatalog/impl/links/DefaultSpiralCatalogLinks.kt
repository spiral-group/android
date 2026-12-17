/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.links

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcatalog.api.SpiralCatalogLinkTarget
import io.element.android.features.spiralcatalog.api.SpiralCatalogLinks
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogResolution

/**
 * [store]'s catalogue, and P4's `resolve(id)` for a link's id, mapped as iOS maps it (I7 § 5 step 2, `ChatsTabFlowCoordinator
 * .handleCatalogLink`). The id goes to Rust as the link carried it: what it is to this build is the catalogue's answer.
 */
@ContributesBinding(AppScope::class)
class DefaultSpiralCatalogLinks(
    private val store: SpiralCatalogStore,
) : SpiralCatalogLinks {
    override suspend fun resolve(templateId: String): SpiralCatalogLinkTarget = when (val load = store.load()) {
        is SpiralCatalogLoad.Loaded -> when (val resolution = load.catalog.resolve(templateId)) {
            is SpiralCatalogResolution.Template -> SpiralCatalogLinkTarget.Template(resolution.item.id)
            SpiralCatalogResolution.NeedsNewerApp -> SpiralCatalogLinkTarget.NeedsUpdate
            SpiralCatalogResolution.Unknown -> SpiralCatalogLinkTarget.NotInCatalogue
        }
        SpiralCatalogLoad.NeedsUpdate -> SpiralCatalogLinkTarget.NeedsUpdate
        SpiralCatalogLoad.Failed -> SpiralCatalogLinkTarget.Failed
    }
}
