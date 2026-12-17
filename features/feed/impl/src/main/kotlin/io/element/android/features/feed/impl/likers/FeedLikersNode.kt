/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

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
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.matrix.api.MatrixClient

/** Who liked a post (W12 § 6.7), a page on Android: a row opens the person's page over it, and Back comes here. */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedLikersNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    service: FeedService,
    store: FeedStore,
    matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    feedOnScreen: FeedOnScreen,
) : Node(buildContext, plugins = plugins) {
    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
    }

    private val target = inputs<FeedTarget.Likers>()
    private val model = FeedLikersModel(
        postId = target.postId,
        scope = lifecycleScope,
        service = service,
        isBlocked = { userId -> matrixClient.ignoredUsersFlow.value.any { it.value == userId } },
    )
    private val presenter = FeedLikersPresenter(model, store, matrixClient, snackbarDispatcher)

    private fun close() = plugins<FeedEntryPoint.Callback>().forEach { it.close() }

    @Composable
    override fun View(modifier: Modifier) {
        FeedPageSnackbars(snackbarDispatcher) { snackbarHost ->
            SpiralFeedLikersView(
                state = presenter.present(),
                onBack = ::close,
                onOpen = { target -> plugins<FeedEntryPoint.Callback>().forEach { it.open(target) } },
                modifier = modifier,
                snackbarHost = snackbarHost,
            )
        }
    }
}
