/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.rememberStoreState
import io.element.android.features.feed.impl.composer.FeedPostSender
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedEngagementMessage
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.reconcile.FeedPagerNotice
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedCounts
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Latest (W12 § 6.1, A19-A21 § 7.4). What it shows comes from the store, so a like or a "gone" shows everywhere at once; how far the
 * list was read, and the pinned post, come from [model], which outlives the tab's root. While the tab is on screen the list is shown
 * to the store, which reads it again when it goes stale.
 */
class FeedLatestPresenter(
    private val model: FeedLatestModel,
    private val store: FeedStore,
    private val engagement: FeedEngagement,
    private val sender: FeedPostSender,
    private val matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val pages: FeedPages,
    private val feedOnScreen: FeedOnScreen,
) : Presenter<FeedLatestState> {
    @Composable
    override fun present(): FeedLatestState {
        val pager by model.pager.state.collectAsState()
        // What the store holds from the first frame: a first page Home read before the tab opened shows at once, pinned post included.
        val list by rememberStoreState(FeedListId.Latest, null) { store.list(FeedListId.Latest) }
        val pinnedId by model.pinnedId.collectAsState()
        val pinnedEntry by rememberStoreState(pinnedId, FeedPostEntry.NotHeld) {
            pinnedId?.let(store::post) ?: flowOf(FeedPostEntry.NotHeld)
        }
        val keptPage by model.keptPage.collectAsState()
        val expectsPinned by model.expectsPinned.collectAsState()
        val newPosts by store.newPostCount.collectAsState()
        val bell by remember { store.badge }.collectAsState(initial = null)
        val line by store.syncLine.collectAsState()
        val ownUser by matrixClient.userProfile.collectAsState()
        val ignored by matrixClient.ignoredUsersFlow.collectAsState()
        var revealed by remember { mutableStateOf(persistentSetOf<String>()) }
        val scrollRequests by model.scrollRequests.collectAsState()
        val pending by store.pendingPosts.collectAsState()
        val sentKeys by store.sentPostKeys.collectAsState()
        var hiding by remember { mutableStateOf<String?>(null) }
        val coroutineScope = rememberCoroutineScope()

        LifecycleStartEffect(model) {
            val onScreen = feedOnScreen.show()
            val shown = store.show(FeedListId.Latest) { model.pager.reread() }
            // A first page that didn't load is read again when the tab shows or the app comes back; a shown one isn't.
            model.pager.onShown()
            onStopOrDispose {
                shown.close()
                onScreen.close()
            }
        }
        LaunchedEffect(model) {
            model.pager.notices.collect { notice ->
                snackbarDispatcher.post(
                    SnackbarMessage(
                        when (notice) {
                            FeedPagerNotice.SlowDown -> SpiralStrings.screen_feed_slow_down
                            FeedPagerNotice.RefreshFailed -> SpiralStrings.screen_feed_refresh_failed
                        }
                    )
                )
            }
        }

        val blocked = remember(ignored) { ignored.map { it.value }.toSet() }
        val content = contentOf(pager.first, hasList = list != null, expectsPinned = expectsPinned)
        val isOffline = (content as? FeedLatestContent.Posts)?.isOffline == true
        // Blocked people's posts leave at once, pinned included (W12 § 6.1); the pinned post shows once, on top.
        val pinned = if (isOffline) keptPage?.pinned else (pinnedEntry as? FeedPostEntry.Held)?.post?.takeIf { it.id == pinnedId }
        val shownPinned = pinned?.takeIf { it.author.userId !in blocked && !it.isHidden }
        val posts = if (isOffline) keptPage?.items.orEmpty() else list?.posts.orEmpty()
        // The person's posts held for review aren't in Latest: they open on their own page once sent, and are in «My posts».
        val items = remember(posts, blocked, shownPinned, pending, sentKeys, isOffline) {
            val shownPosts = posts.filter { it.author.userId !in blocked && it.id != shownPinned?.id }
                .map { FeedLatestItem.Post(it, key = sentKeys[it.id] ?: it.id) }
            // A sent post takes its row's key: while both show for a moment, the post is the row (W12 § 10.4).
            val postKeys = shownPosts.mapTo(HashSet()) { it.key }
            val rows = if (isOffline) emptyList() else pending.filter { it.key !in postKeys }.map { FeedLatestItem.Pending(it) }
            (rows + shownPosts).toImmutableList()
        }

        fun postSnackbar(message: FeedEngagementMessage) = snackbarDispatcher.post(SnackbarMessage(message.words))

        fun handleEvent(event: FeedLatestEvent) {
            when (event) {
                FeedLatestEvent.PullToRefresh -> model.pager.loadFirst(asked = true)
                is FeedLatestEvent.LoadMore -> model.pager.loadMore(event.asked)
                FeedLatestEvent.Retry -> model.pager.retryFirst()
                is FeedLatestEvent.ScrolledToTop -> model.scrolledToTop(event.request)
                FeedLatestEvent.TapPill -> {
                    store.clearNewPosts()
                    model.requestScrollToTop()
                    model.pager.loadFirst(asked = true)
                }
                is FeedLatestEvent.Card -> when (event.action) {
                    FeedCardAction.Reveal -> revealed = revealed.add(event.postId)
                    // Through the session's engagement: a refusal brings back what showed, whatever the screen does meanwhile.
                    FeedCardAction.Like -> coroutineScope.launch {
                        engagement.toggleLike(event.postId).message?.let(::postSnackbar)
                    }
                    // Not optimistic: the post leaves when the server said yes.
                    FeedCardAction.Hide -> if (hiding == null) {
                        hiding = event.postId
                        coroutineScope.launch {
                            try {
                                engagement.setHidden(event.postId, isHidden = true).message?.let(::postSnackbar)
                            } finally {
                                hiding = null
                            }
                        }
                    }
                    else -> Unit
                }
                // The same text and key, once more; nothing is sent again by itself.
                is FeedLatestEvent.RetryPost -> sender.retry(event.key)
                is FeedLatestEvent.DiscardPost -> store.discardPost(event.key)
            }
        }

        // One sink for the screen's life, so that a state's change doesn't make every card new.
        val latestHandler by rememberUpdatedState<(FeedLatestEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedLatestEvent -> latestHandler(event) } }

        return FeedLatestState(
            content = content,
            pinned = shownPinned,
            items = items,
            more = if (content is FeedLatestContent.Posts && !isOffline) pager.more else FeedMoreRow.Idle,
            pill = FeedCounts.newPosts(newPosts).takeIf { content is FeedLatestContent.Posts },
            isRefreshing = pager.isRefreshing,
            scrollToTopRequest = scrollRequests.pending,
            bell = bell,
            ownUser = ownUser,
            line = line,
            revealed = revealed.toImmutableSet(),
            isHiding = hiding != null,
            pages = pages,
            eventSink = eventSink,
        )
    }
}

private val FeedEngagementResult.message: FeedEngagementMessage?
    get() = when (this) {
        is FeedEngagementResult.Done -> message
        is FeedEngagementResult.Refused -> message
        FeedEngagementResult.Ignored -> null
    }

/**
 * A list the store holds already shows while its first page is read again, as when Home was built anew. A shown first page is the list
 * only once the store's list is here: before it, it is the placeholders, never an empty feed (no jumps).
 */
internal fun contentOf(first: FeedFirstPage, hasList: Boolean, expectsPinned: Boolean): FeedLatestContent = when (first) {
    FeedFirstPage.Loading, FeedFirstPage.Shown -> if (hasList) FeedLatestContent.Posts(isOffline = false) else FeedLatestContent.Loading(expectsPinned)
    FeedFirstPage.Offline -> FeedLatestContent.Posts(isOffline = true)
    FeedFirstPage.Unavailable -> FeedLatestContent.Unavailable
    is FeedFirstPage.Failed -> FeedLatestContent.Failed
}

/** W12 § 4's snackbars. */
private val FeedEngagementMessage.words: Int
    get() = when (this) {
        FeedEngagementMessage.LikeRateLimited -> SpiralStrings.screen_feed_like_rate_limited
        FeedEngagementMessage.PostNotAvailable -> SpiralStrings.screen_feed_post_not_available_title
        FeedEngagementMessage.LikeFailed -> SpiralStrings.screen_feed_like_failed
        FeedEngagementMessage.UnlikeFailed -> SpiralStrings.screen_feed_unlike_failed
        FeedEngagementMessage.Hidden -> SpiralStrings.screen_feed_hidden
        FeedEngagementMessage.HideFailed -> SpiralStrings.screen_feed_hide_failed
    }
