/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.agents.api.AgentsEntryPoint
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.libraries.architecture.createNode

@ContributesBinding(AppScope::class)
class DefaultAgentsEntryPoint : AgentsEntryPoint {
    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: AgentsInitialTarget,
        callback: AgentsEntryPoint.Callback,
    ): Node = parentNode.createNode<AgentsFlowNode>(buildContext, listOf(target, callback))
}
