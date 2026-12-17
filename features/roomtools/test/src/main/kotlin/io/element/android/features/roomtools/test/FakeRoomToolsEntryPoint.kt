/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.test

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.RoomToolsEntryPoint
import io.element.android.features.roomtools.api.RoomToolsTarget
import io.element.android.tests.testutils.lambda.lambdaError

class FakeRoomToolsEntryPoint(
    // The chat's tools last, so that a trailing lambda stays theirs
    private val createAgentToolsNodeLambda: (Node, BuildContext, AgentToolsTarget) -> Node = { _, _, _ -> lambdaError() },
    private val createNodeLambda: (Node, BuildContext, RoomToolsTarget, RoomToolsEntryPoint.Callback) -> Node = { _, _, _, _ -> lambdaError() },
) : RoomToolsEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext, target: RoomToolsTarget, callback: RoomToolsEntryPoint.Callback): Node =
        createNodeLambda(parentNode, buildContext, target, callback)

    override fun createAgentToolsNode(parentNode: Node, buildContext: BuildContext, target: AgentToolsTarget): Node =
        createAgentToolsNodeLambda(parentNode, buildContext, target)
}
