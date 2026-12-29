/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.plugin.plugins
import com.bumble.appyx.core.state.MutableSavedStateMap
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.components.FeedPageSnackbars
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.feedLinkRouting
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralScreenObserver
import io.element.android.libraries.spiralpush.api.SpiralTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

/** A post's page (W12 § 6.3) over Home or another of the Feed's pages; it closes itself once the post is deleted. */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedPostNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    service: FeedService,
    store: FeedStore,
    engagement: FeedEngagement,
    matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    entryPoint: FeedEntryPoint,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
    feedOnScreen: FeedOnScreen,
    permalinkParser: PermalinkParser,
    spiralOnScreen: SpiralOnScreen,
    spiralNotificationCleaner: SpiralNotificationCleaner,
    deletes: FeedPostDeletes,
    commentDrafts: FeedCommentDraftsMemory,
) : Node(buildContext, plugins = plugins) {
    private val target = inputs<FeedTarget.Post>()

    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
        // While the post is open its likes, comments and replies show nothing, and opening it takes theirs away (W1 § 5, § 6)
        lifecycle.addObserver(
            SpiralScreenObserver(spiralOnScreen, spiralNotificationCleaner, matrixClient.sessionId, SpiralTarget.Post(target.postId.lowercase(Locale.ROOT)))
        )
    }
    private val pages = FeedPages.of(entryPoint)
    private val model = FeedPostModel(
        postId = target.postId,
        scope = lifecycleScope,
        sessionScope = sessionCoroutineScope,
        service = service,
        store = store,
        engagement = engagement,
        snackbarDispatcher = snackbarDispatcher,
        deletes = deletes,
        drafts = commentDrafts.of(matrixClient),
        restored = FeedPostSavedState.restore(buildContext.savedStateMap),
        onClose = ::close,
    )
    private val presenter = FeedPostPagePresenter(
        model = model,
        store = store,
        service = service,
        matrixClient = matrixClient,
        snackbarDispatcher = snackbarDispatcher,
        pages = pages,
        focusedCommentId = target.commentId,
    )

    init {
        // Appyx creates the page (onCreate) inside its stack's update, before the stack holds it, where its close finds it: so the
        // settle is posted to the main thread, not run there and then (lifecycleScope is Main.immediate). It lands once the stack holds
        // the page, also under another page, which then closes unseen rather than when the person comes back to it.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                lifecycleScope.launch(Dispatchers.Main) { model.settleRestoredDelete() }
            }
        })
    }

    /** This page, wherever it is in the stack now: an answer that comes after another page was pushed over it closes only this one. */
    private fun close() = plugins<FeedEntryPoint.Callback>().forEach { it.close() }

    private val linkRouting = feedLinkRouting(permalinkParser)

    override fun onSaveInstanceState(state: MutableSavedStateMap) {
        super.onSaveInstanceState(state)
        model.savedState().save(state)
    }

    @Composable
    override fun View(modifier: Modifier) {
        FeedPageSnackbars(snackbarDispatcher) { snackbarHost ->
            SpiralFeedPostPageView(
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
