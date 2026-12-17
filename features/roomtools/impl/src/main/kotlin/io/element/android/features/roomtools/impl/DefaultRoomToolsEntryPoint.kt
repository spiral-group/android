/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.RoomToolsEntryPoint
import io.element.android.features.roomtools.api.RoomToolsTarget
import io.element.android.features.roomtools.impl.agent.AgentToolsFlowNode
import io.element.android.libraries.architecture.createNode

@ContributesBinding(AppScope::class)
class DefaultRoomToolsEntryPoint : RoomToolsEntryPoint {
    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: RoomToolsTarget,
        callback: RoomToolsEntryPoint.Callback,
    ): Node = parentNode.createNode<RoomToolsFlowNode>(buildContext, listOf(target, callback))

    override fun createAgentToolsNode(parentNode: Node, buildContext: BuildContext, target: AgentToolsTarget): Node =
        parentNode.createNode<AgentToolsFlowNode>(buildContext, listOf(target))
}
