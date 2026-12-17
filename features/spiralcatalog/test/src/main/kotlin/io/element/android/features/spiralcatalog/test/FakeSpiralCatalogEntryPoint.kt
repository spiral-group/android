/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.test

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import io.element.android.features.spiralcatalog.api.SpiralCatalogEntryPoint
import io.element.android.tests.testutils.lambda.lambdaError

class FakeSpiralCatalogEntryPoint(
    private val createNodeLambda: (Node, BuildContext, SpiralCatalogEntryPoint.Params, SpiralCatalogEntryPoint.Callback) -> Node =
        { _, _, _, _ -> lambdaError() },
) : SpiralCatalogEntryPoint {
    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        params: SpiralCatalogEntryPoint.Params,
        callback: SpiralCatalogEntryPoint.Callback,
    ): Node = createNodeLambda(parentNode, buildContext, params, callback)
}
