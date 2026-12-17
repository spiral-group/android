/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.reconcile.FeedPagerNotice
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.persistentListOf

/**
 * «From Spiral» (W12 § 6.8): read when the page shows and again when the store says the notices changed; a failed read is its error
 * with Retry, never "no notices". The statements are drawn line by line, none dropped or merged.
 */
class FeedNoticesPresenter(
    private val model: FeedNoticesModel,
    private val store: FeedStore,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val pages: FeedPages,
) : Presenter<FeedNoticesState> {
    @Composable
    override fun present(): FeedNoticesState {
        val pager by model.pager.state.collectAsState()
        val notices by model.notices.collectAsState()
        val line by store.syncLine.collectAsState()

        LifecycleStartEffect(model) {
            val shown = store.show(FeedListId.Notices) { model.pager.reread() }
            // A first page that didn't load is read again when the page shows again; a shown one isn't.
            model.pager.onShown()
            onStopOrDispose { shown.close() }
        }
        LaunchedEffect(model) {
            model.pager.notices.collect {
                val words = when (it) {
                    FeedPagerNotice.SlowDown -> SpiralStrings.screen_feed_slow_down
                    FeedPagerNotice.RefreshFailed -> SpiralStrings.screen_feed_notices_refresh_failed
                }
                snackbarDispatcher.post(SnackbarMessage(words))
            }
        }

        // The rows follow their pager: a first page that failed is its error with Retry, whatever was read before
        val first = pager.first
        val content = when {
            first == FeedFirstPage.Unavailable -> FeedNoticesContent.Unavailable
            first is FeedFirstPage.Failed -> FeedNoticesContent.Failed
            notices != null -> FeedNoticesContent.Shown(
                isEmpty = first == FeedFirstPage.Shown && notices.isNullOrEmpty() && pager.more == FeedMoreRow.Exhausted,
            )
            else -> FeedNoticesContent.Loading
        }

        fun handleEvent(event: FeedNoticesEvent) {
            when (event) {
                FeedNoticesEvent.Retry -> model.pager.retryFirst()
                is FeedNoticesEvent.LoadMore -> model.pager.loadMore(event.asked)
                is FeedNoticesEvent.Appeared -> model.markRead(event.noticeId)
            }
        }

        val handler by rememberUpdatedState<(FeedNoticesEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedNoticesEvent -> handler(event) } }
        val isShown = content is FeedNoticesContent.Shown
        return FeedNoticesState(
            content = content,
            notices = notices ?: persistentListOf(),
            // The bottom row follows the pager: none until its first page is shown
            more = if (isShown && first == FeedFirstPage.Shown) pager.more else FeedMoreRow.Exhausted,
            line = line,
            pages = pages,
            eventSink = eventSink,
        )
    }
}
