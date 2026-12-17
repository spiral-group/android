/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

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
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.components.FeedPageSnackbars
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralScreenObserver
import io.element.android.libraries.spiralpush.api.SpiralTarget

/** The bell's page (W12 § 6.7) over Latest or a post; a row opens its post over it, «From Spiral» the notices. */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedActivityNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    service: FeedService,
    store: FeedStore,
    matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    entryPoint: FeedEntryPoint,
    feedOnScreen: FeedOnScreen,
    spiralOnScreen: SpiralOnScreen,
    spiralNotificationCleaner: SpiralNotificationCleaner,
) : Node(buildContext, plugins = plugins) {
    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
        // While it is open the activity's pushes show nothing, and opening it takes theirs away (W1 § 5, § 6; A13 commit 8)
        lifecycle.addObserver(SpiralScreenObserver(spiralOnScreen, spiralNotificationCleaner, matrixClient.sessionId, SpiralTarget.Activity))
    }

    private val model = FeedActivityModel(scope = lifecycleScope, service = service, store = store)
    private val presenter = FeedActivityPresenter(model, store, snackbarDispatcher, FeedPages.of(entryPoint))

    private fun close() = plugins<FeedEntryPoint.Callback>().forEach { it.close() }

    @Composable
    override fun View(modifier: Modifier) {
        FeedPageSnackbars(snackbarDispatcher) { snackbarHost ->
            SpiralFeedActivityView(
                state = presenter.present(),
                onBack = ::close,
                onOpen = { target -> plugins<FeedEntryPoint.Callback>().forEach { it.open(target) } },
                modifier = modifier,
                snackbarHost = snackbarHost,
            )
        }
    }
}
