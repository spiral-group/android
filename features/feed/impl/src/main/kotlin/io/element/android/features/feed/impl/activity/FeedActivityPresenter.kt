/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet

/**
 * The bell's page (W12 § 6.7): read when it shows and again when the store says the activity changed; a failed read is its error with
 * Retry, never "nothing yet". «From Spiral» leads to the notices when the person has any.
 */
class FeedActivityPresenter(
    private val model: FeedActivityModel,
    private val store: FeedStore,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val pages: FeedPages,
) : Presenter<FeedActivityState> {
    @Composable
    override fun present(): FeedActivityState {
        val pager by model.pager.state.collectAsState()
        val entries by model.entries.collectAsState()
        val hasNotices by model.hasNotices.collectAsState()
        val noticesUnread by store.noticesUnread.collectAsState()
        val line by store.syncLine.collectAsState()
        // Survives rotation and process death: a set of ids
        var revealed by rememberSaveable { mutableStateOf(emptySet<String>()) }

        LaunchedEffect(model) { model.readNotices() }
        LaunchedEffect(noticesUnread) { model.onNoticesUnread(noticesUnread) }
        LifecycleStartEffect(model) {
            val shown = store.show(FeedListId.Activity) { model.pager.reread() }
            // A first page that didn't load is read again when the page shows again; a shown one isn't.
            model.pager.onShown()
            onStopOrDispose { shown.close() }
        }
        LaunchedEffect(model) {
            model.pager.notices.collect {
                val words = when (it) {
                    FeedPagerNotice.SlowDown -> SpiralStrings.screen_feed_slow_down
                    FeedPagerNotice.RefreshFailed -> SpiralStrings.screen_feed_activity_refresh_failed
                }
                snackbarDispatcher.post(SnackbarMessage(words))
            }
        }

        // The rows follow their pager: a first page that failed is its error with Retry, whatever was read before
        val first = pager.first
        val content = when {
            first == FeedFirstPage.Unavailable -> FeedActivityContent.Unavailable
            first is FeedFirstPage.Failed -> FeedActivityContent.Failed
            entries != null -> FeedActivityContent.Shown(
                isEmpty = first == FeedFirstPage.Shown && entries.isNullOrEmpty() && pager.more == FeedMoreRow.Exhausted,
            )
            else -> FeedActivityContent.Loading
        }

        fun handleEvent(event: FeedActivityEvent) {
            when (event) {
                FeedActivityEvent.Retry -> model.pager.retryFirst()
                is FeedActivityEvent.LoadMore -> model.pager.loadMore(event.asked)
                is FeedActivityEvent.Reveal -> revealed = revealed + event.entryId
            }
        }

        val handler by rememberUpdatedState<(FeedActivityEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedActivityEvent -> handler(event) } }
        val isShown = content is FeedActivityContent.Shown
        val hasUnreadNotices = noticesUnread?.let { it > 0 } == true
        return FeedActivityState(
            content = content,
            entries = entries.orEmpty().toImmutableList(),
            // The bottom row follows the pager: none until its first page is shown
            more = if (isShown && first == FeedFirstPage.Shown) pager.more else FeedMoreRow.Exhausted,
            // Only with the notices' page; whatever the activity, as iOS's showsFromSpiral: notices are not activity
            notices = FeedActivityNoticesRow(unread = noticesUnread ?: 0).takeIf { pages.notices && (hasNotices || hasUnreadNotices) },
            revealed = revealed.toImmutableSet(),
            line = line,
            pages = pages,
            eventSink = eventSink,
        )
    }
}
