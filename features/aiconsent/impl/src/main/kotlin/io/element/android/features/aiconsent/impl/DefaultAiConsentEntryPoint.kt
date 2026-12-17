/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.libraries.architecture.createNode

@ContributesBinding(AppScope::class)
class DefaultAiConsentEntryPoint : AiConsentEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext): Node = parentNode.createNode<AiConsentNode>(buildContext)

    override fun createToolNode(parentNode: Node, buildContext: BuildContext, toolName: Int, callback: AiConsentEntryPoint.ToolCallback): Node =
        parentNode.createNode<AiConsentNode>(buildContext, listOf(AiConsentNode.ToolInputs(toolName), callback))
}
