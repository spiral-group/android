/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.ftue.api.FtueEntryPoint
import io.element.android.features.ftue.impl.DefaultFtueEntryPoint
import io.element.android.libraries.architecture.createNode

@ContributesBinding(AppScope::class, replaces = [DefaultFtueEntryPoint::class])
class SpiralFtueEntryPoint : FtueEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext): Node = parentNode.createNode<SpiralFtueFlowNode>(buildContext)
}
