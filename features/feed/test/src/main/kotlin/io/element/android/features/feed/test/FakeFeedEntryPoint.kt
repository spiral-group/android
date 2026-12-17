/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.test

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget

/** Has every page; each one made is in [targets], and [callbacks] has each page's callback by its target. */
class FakeFeedEntryPoint(private val canOpenResult: (FeedTarget) -> Boolean = { true }) : FeedEntryPoint {
    private val _targets = mutableListOf<FeedTarget>()
    val targets: List<FeedTarget> get() = _targets

    private val _callbacks = mutableMapOf<FeedTarget, FeedEntryPoint.Callback>()
    val callbacks: Map<FeedTarget, FeedEntryPoint.Callback> get() = _callbacks

    /** The last page's. */
    var callback: FeedEntryPoint.Callback? = null
        private set

    override fun canOpen(target: FeedTarget): Boolean = canOpenResult(target)

    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: FeedTarget,
        callback: FeedEntryPoint.Callback,
    ): Node {
        _targets += target
        _callbacks[target] = callback
        this.callback = callback
        return node(buildContext) {}
    }
}
