/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.features.feed.impl.post.words
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map

/** Who liked a post (W12 § 6.7): read when the page shows, and again when the post's likes move; a failed read is never "nobody". */
class FeedLikersPresenter(
    private val model: FeedLikersModel,
    private val store: FeedStore,
    private val matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<FeedLikersState> {
    @Composable
    override fun present(): FeedLikersState {
        val pager by model.pager.state.collectAsState()
        val likers by model.likers.collectAsState()
        val ignored by matrixClient.ignoredUsersFlow.collectAsState()

        LifecycleStartEffect(model) {
            model.pager.onShown()
            onStopOrDispose {}
        }
        LaunchedEffect(model) {
            model.pager.notices.collect { snackbarDispatcher.post(SnackbarMessage(it.words)) }
        }
        // The likes moved: who liked it is read again, under what shows.
        LaunchedEffect(model) {
            store.post(model.postId)
                .filterIsInstance<FeedPostEntry.Held>()
                .map { it.post.counts.likes }
                .distinctUntilChanged()
                .drop(1)
                .collect { model.pager.reread() }
        }

        val blocked = remember(ignored) { ignored.mapTo(HashSet()) { it.value } }
        val shown = likers?.filterNot { it.author.userId in blocked }.orEmpty()
        // The rows follow their pager: a first page that failed is its error with Retry, whatever was read before
        val first = pager.first
        val content = when {
            first == FeedFirstPage.Unavailable -> FeedLikersContent.Unavailable
            first is FeedFirstPage.Failed -> if (first.error == FeedError.NotFound) FeedLikersContent.NotAvailable else FeedLikersContent.Failed
            likers != null -> FeedLikersContent.Shown(isEmpty = first == FeedFirstPage.Shown && shown.isEmpty() && pager.more == FeedMoreRow.Exhausted)
            else -> FeedLikersContent.Loading
        }

        fun handleEvent(event: FeedLikersEvent) {
            when (event) {
                FeedLikersEvent.Retry -> model.pager.retryFirst()
                is FeedLikersEvent.LoadMore -> model.pager.loadMore(event.asked)
            }
        }

        val handler by rememberUpdatedState<(FeedLikersEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedLikersEvent -> handler(event) } }
        return FeedLikersState(
            content = content,
            likers = shown.toImmutableList(),
            // The bottom row follows the pager: none until its first page is shown
            more = if (content is FeedLikersContent.Shown && first == FeedFirstPage.Shown) pager.more else FeedMoreRow.Exhausted,
            eventSink = eventSink,
        )
    }
}
