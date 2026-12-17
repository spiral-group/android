/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedLinkRouting
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.composer.FeedPostSender
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.icons.CompoundDrawables
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * The Feed tab of Home (W12 § 6.1). Its badge is the bell's, unread activity and notices, read by the store with the sync and not by
 * the tab; Latest's first page is read when Home is built, so the first visit doesn't wait. The «+» beside the bar writes a post (AD21).
 */
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class)
class FeedHomeTab(
    private val service: FeedService,
    private val store: FeedStore,
    private val engagement: FeedEngagement,
    private val matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val dispatchers: CoroutineDispatchers,
    private val sender: FeedPostSender,
    private val entryPoint: FeedEntryPoint,
    private val feedOnScreen: FeedOnScreen,
    private val permalinkParser: PermalinkParser,
) : HomeTabContribution {
    override val tab = HomeTab.Feed
    override val badgeCount: Flow<Int> = store.badge.map { it ?: 0 }
    override val fab = HomeTabFab(
        icon = CompoundDrawables.ic_compound_compose,
        label = SpiralStrings.screen_feed_composer_title,
        route = HomeRoute.Feed(FeedTarget.Composer),
    )

    /** The pages this build has: nothing on Latest promises one it hasn't. */
    private val pages = FeedPages.of(entryPoint)

    /** One per Home: a Home built anew reads again, and its root's list stays while other tabs show. */
    private val homeModel = MutableStateFlow<FeedLatestModel?>(null)

    /** This Home's. */
    internal val currentModel: FeedLatestModel? get() = homeModel.value

    override fun onHomeBuilt(homeScope: CoroutineScope) {
        homeModel.value = FeedLatestModel(homeScope, service, store, dispatchers).apply { start() }
    }

    @Composable
    override fun Render(scope: HomeTabScope, modifier: Modifier) {
        val current by homeModel.collectAsState()
        val model = current ?: return
        val presenter = remember(model) { FeedLatestPresenter(model, store, engagement, sender, matrixClient, snackbarDispatcher, pages, feedOnScreen) }
        val routing = remember(scope) { FeedLinkRouting(permalinkParser) { scope.open(HomeRoute.Link(it)) } }
        SpiralFeedLatestView(
            state = presenter.present(),
            scope = scope,
            onOpen = { scope.open(HomeRoute.Feed(it)) },
            modifier = modifier,
            linkRouting = routing,
        )
    }
}
