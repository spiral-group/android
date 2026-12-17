/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.activity.FeedActivityNode
import io.element.android.features.feed.impl.author.FeedAuthorNode
import io.element.android.features.feed.impl.composer.FeedComposerNode
import io.element.android.features.feed.impl.likers.FeedLikersNode
import io.element.android.features.feed.impl.notices.FeedNoticesNode
import io.element.android.features.feed.impl.post.FeedPostNode
import io.element.android.features.feed.impl.report.FeedReportNode
import io.element.android.features.feed.impl.share.FeedShareFlowNode
import io.element.android.libraries.architecture.createNode

/** The composer (F2); the post, the author, own posts and the likers (F3); the activity, the notices, reports and sharing (F4). */
@ContributesBinding(AppScope::class)
class DefaultFeedEntryPoint : FeedEntryPoint {
    override fun canOpen(target: FeedTarget): Boolean = when (target) {
        FeedTarget.Composer, is FeedTarget.Post, is FeedTarget.Author, FeedTarget.OwnPosts, is FeedTarget.Likers -> true
        FeedTarget.Activity, FeedTarget.Notices, is FeedTarget.Report, is FeedTarget.Share -> true
    }

    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: FeedTarget,
        callback: FeedEntryPoint.Callback,
    ): Node = when (target) {
        FeedTarget.Composer -> parentNode.createNode<FeedComposerNode>(buildContext, listOf(callback))
        is FeedTarget.Post -> parentNode.createNode<FeedPostNode>(buildContext, listOf(target, callback))
        is FeedTarget.Author, FeedTarget.OwnPosts -> parentNode.createNode<FeedAuthorNode>(buildContext, listOf(target, callback))
        is FeedTarget.Likers -> parentNode.createNode<FeedLikersNode>(buildContext, listOf(target, callback))
        FeedTarget.Activity -> parentNode.createNode<FeedActivityNode>(buildContext, listOf(callback))
        FeedTarget.Notices -> parentNode.createNode<FeedNoticesNode>(buildContext, listOf(callback))
        is FeedTarget.Report -> parentNode.createNode<FeedReportNode>(buildContext, listOf(target, callback))
        is FeedTarget.Share -> parentNode.createNode<FeedShareFlowNode>(buildContext, listOf(target, callback))
    }
}
