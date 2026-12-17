/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.test

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import io.element.android.features.agents.api.AgentsEntryPoint
import io.element.android.features.agents.api.AgentsInitialTarget

/** Makes an empty node and keeps what it was asked for, the callback to call it back. */
class FakeAgentsEntryPoint : AgentsEntryPoint {
    private val _targets = mutableListOf<AgentsInitialTarget>()
    val targets: List<AgentsInitialTarget> get() = _targets

    var callback: AgentsEntryPoint.Callback? = null
        private set

    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: AgentsInitialTarget,
        callback: AgentsEntryPoint.Callback,
    ): Node {
        _targets += target
        this.callback = callback
        return node(buildContext) {}
    }
}
