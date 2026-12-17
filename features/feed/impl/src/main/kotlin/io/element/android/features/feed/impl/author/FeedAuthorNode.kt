/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.plugin.plugins
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.components.FeedPageSnackbars
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.feedLinkRouting
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.permalink.PermalinkParser

/** An author's page, or the person's own posts (W12 § 6.6), over Home or another of the Feed's pages. */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedAuthorNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    service: FeedService,
    store: FeedStore,
    engagement: FeedEngagement,
    matrixClient: MatrixClient,
    startDMAction: StartDMAction,
    private val snackbarDispatcher: SnackbarDispatcher,
    entryPoint: FeedEntryPoint,
    feedOnScreen: FeedOnScreen,
    permalinkParser: PermalinkParser,
) : Node(buildContext, plugins = plugins) {
    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
    }

    private val target = inputs<FeedTarget>()
    private val author = target as? FeedTarget.Author
    private val model = FeedAuthorModel(
        author = author?.userId,
        ownUserId = matrixClient.sessionId.value,
        scope = lifecycleScope,
        service = service,
        store = store,
    )
    private val presenter = FeedAuthorPresenter(
        model = model,
        author = author?.author,
        store = store,
        engagement = engagement,
        matrixClient = matrixClient,
        startDMAction = startDMAction,
        snackbarDispatcher = snackbarDispatcher,
        pages = FeedPages.of(entryPoint),
        onOpenRoom = { roomId -> plugins<FeedEntryPoint.Callback>().forEach { it.openRoom(roomId) } },
        onClose = ::close,
    )

    private fun close() = plugins<FeedEntryPoint.Callback>().forEach { it.close() }

    private val linkRouting = feedLinkRouting(permalinkParser)

    @Composable
    override fun View(modifier: Modifier) {
        FeedPageSnackbars(snackbarDispatcher) { snackbarHost ->
            SpiralFeedAuthorView(
                state = presenter.present(),
                onBack = ::close,
                onOpen = { target -> plugins<FeedEntryPoint.Callback>().forEach { it.open(target) } },
                linkRouting = linkRouting,
                modifier = modifier,
                snackbarHost = snackbarHost,
            )
        }
    }
}
