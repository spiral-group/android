/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcatalog.api.SpiralCatalogEntryPoint
import io.element.android.libraries.architecture.createNode

@ContributesBinding(AppScope::class)
class DefaultSpiralCatalogEntryPoint : SpiralCatalogEntryPoint {
    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        params: SpiralCatalogEntryPoint.Params,
        callback: SpiralCatalogEntryPoint.Callback,
    ): Node = parentNode.createNode<CatalogFlowNode>(buildContext, listOf(params, callback))
}
