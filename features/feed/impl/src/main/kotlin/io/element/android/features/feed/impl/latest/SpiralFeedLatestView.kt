/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedBottomRow
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedEmptyState
import io.element.android.features.feed.impl.components.FeedLinkRouting
import io.element.android.features.feed.impl.components.FeedPostCardStyle
import io.element.android.features.feed.impl.components.FeedSyncCapsule
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.SpiralFeedPendingPostRow
import io.element.android.features.feed.impl.components.SpiralFeedPostCard
import io.element.android.features.feed.impl.components.SpiralFeedPostPlaceholders
import io.element.android.features.feed.impl.components.rememberFeedLinkOpener
import io.element.android.features.feed.impl.components.rememberFeedNow
import io.element.android.features.feed.impl.post.toRef
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabReselectionEffect
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.atomic.atoms.CounterAtom
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedCounts
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The rows before the end at which the next page is asked for (W12 § 10.4 [A]). */
private const val PREFETCH_ROWS = 5

/**
 * Latest (W12 § 6.1): the person's avatar for their own posts, the title, the bell; the pinned post, the person's posts on their way,
 * the list and its bottom row. The only list with pull to refresh (decision 289). Nothing that appears over it moves what the person
 * reads: the pill and the connection line float over its top.
 */
@Composable
fun SpiralFeedLatestView(
    state: FeedLatestState,
    scope: HomeTabScope,
    onOpen: (FeedTarget) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    fixedNow: Instant? = null,
    /** Where a person or room link opens; without it, the app's handler (previews). */
    linkRouting: FeedLinkRouting? = null,
) {
    HomeTabReselectionEffect(scope) { listState.animateScrollToItem(0) }
    // Each request once: the model of this Home knows which it has seen, also one made while another page covered the tab.
    val eventSink by rememberUpdatedState(state.eventSink)
    LaunchedEffect(state.scrollToTopRequest) {
        val request = state.scrollToTopRequest ?: return@LaunchedEffect
        listState.requestScrollToItem(0)
        eventSink(FeedLatestEvent.ScrolledToTop(request))
    }
    HomeTabPage(
        title = stringResource(SpiralStrings.screen_home_tab_feed),
        scope = scope,
        modifier = modifier,
        navigationIcon = { OwnPostsButton(state = state, onClick = { onOpen(FeedTarget.OwnPosts) }.takeIf { state.pages.ownPosts }) },
        // «N new posts» takes the title's place, as on iOS: the bar keeps its height, so no row moves.
        titleReplacement = state.pill?.takeIf { state.content is FeedLatestContent.Posts }?.let { pill ->
            { NewPostsPill(pill = pill, onClick = { state.eventSink(FeedLatestEvent.TapPill) }) }
        },
        actions = { Bell(count = state.bell, onClick = { onOpen(FeedTarget.Activity) }.takeIf { state.pages.activity }) },
    ) { contentPadding ->
        FeedLatestContentView(
            linkRouting = linkRouting,
            state = state,
            contentPadding = contentPadding,
            listState = listState,
            onOpen = onOpen,
            fixedNow = fixedNow,
        )
    }
    if (state.isHiding) HidingProgress()
}

/** A hide that takes a moment: progress after [HIDE_PROGRESS_DELAY], so a quick answer doesn't flash it (W12 § 4). */
@Composable
private fun HidingProgress() {
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(HIDE_PROGRESS_DELAY)
        isShown = true
    }
    if (isShown) ProgressDialog(modifier = Modifier.testTag(TestTags.spiralFeedHideProgress))
}

private val HIDE_PROGRESS_DELAY = 200.milliseconds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedLatestContentView(
    linkRouting: FeedLinkRouting?,
    state: FeedLatestState,
    contentPadding: PaddingValues,
    listState: LazyListState,
    onOpen: (FeedTarget) -> Unit,
    fixedNow: Instant?,
) {
    val now = rememberFeedNow(fixedNow)
    // W12 § 9: a person or room link opens in the app
    val openLink = rememberFeedLinkOpener(linkRouting)
    // One for the screen's life: a card that didn't change isn't drawn again when another one did.
    val latestState by rememberUpdatedState(state)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val onCard: (String, FeedCardAction) -> Unit = remember(openLink) {
        { postId, action ->
            when (action) {
                FeedCardAction.OpenPost, FeedCardAction.Comment -> latestOnOpen(FeedTarget.Post(postId))
                FeedCardAction.OpenLikers -> latestOnOpen(FeedTarget.Likers(postId))
                FeedCardAction.Share -> latestOnOpen(FeedTarget.Share(postId))
                FeedCardAction.Report -> latestOnOpen(FeedTarget.Report(FeedReportSubject.Post(postId)))
                is FeedCardAction.OpenLink -> openLink(action.url)
                FeedCardAction.OpenAuthor -> latestState.authorOf(postId)?.let { latestOnOpen(FeedTarget.Author(it.userId, it.toRef())) }
                FeedCardAction.Like, FeedCardAction.Hide, FeedCardAction.Reveal -> latestState.eventSink(FeedLatestEvent.Card(postId, action))
            }
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = { state.eventSink(FeedLatestEvent.PullToRefresh) },
            modifier = Modifier.fillMaxSize(),
        ) {
            when (val content = state.content) {
                is FeedLatestContent.Loading -> SpiralFeedPostPlaceholders(showsPinned = content.showsPinned, contentPadding = contentPadding)
                FeedLatestContent.Unavailable -> FeedEmptyState(
                    icon = CompoundIcons.Offline(),
                    title = stringResource(SpiralStrings.screen_feed_unavailable_title),
                    message = stringResource(SpiralStrings.screen_feed_unavailable_message),
                    contentPadding = contentPadding,
                    onRetry = { state.eventSink(FeedLatestEvent.Retry) },
                )
                FeedLatestContent.Failed -> FeedEmptyState(
                    icon = CompoundIcons.Error(),
                    title = stringResource(SpiralStrings.screen_feed_load_failed_title),
                    message = stringResource(SpiralStrings.screen_feed_load_failed_message),
                    contentPadding = contentPadding,
                    onRetry = { state.eventSink(FeedLatestEvent.Retry) },
                )
                is FeedLatestContent.Posts -> PostList(
                    state = state,
                    onOpen = onOpen,
                    isOffline = content.isOffline,
                    contentPadding = contentPadding,
                    listState = listState,
                    now = now,
                    onCard = onCard,
                )
            }
        }
        // Over the list's top, so that neither moves a row (W12 § 10.4).
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // The offline banner says it already, with Retry.
            FeedSyncCapsule(line = state.line.takeUnless { (state.content as? FeedLatestContent.Posts)?.isOffline == true })
        }
    }
}

private fun FeedLatestState.authorOf(postId: String): FeedAuthor? {
    val post = pinned?.takeIf { it.id == postId }
        ?: items.firstNotNullOfOrNull { (it as? FeedLatestItem.Post)?.post?.takeIf { post -> post.id == postId } }
    return post?.author
}

@Composable
private fun PostList(
    state: FeedLatestState,
    onOpen: (FeedTarget) -> Unit,
    isOffline: Boolean,
    contentPadding: PaddingValues,
    listState: LazyListState,
    now: Instant,
    onCard: (String, FeedCardAction) -> Unit,
) {
    val latestState by rememberUpdatedState(state)
    // The next page is asked for a few rows before the end; the bottom row stays what the person sees.
    LaunchedEffect(listState) {
        // The row's state is read with the position: a page that lands while the end is in view asks for the next one.
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - PREFETCH_ROWS && latestState.more == FeedMoreRow.Idle
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { latestState.eventSink(FeedLatestEvent.LoadMore(asked = false)) }
    }
    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralFeedList),
    ) {
        if (isOffline) {
            item(key = KEY_OFFLINE, contentType = KEY_OFFLINE) {
                OfflineBanner(onRetry = { state.eventSink(FeedLatestEvent.Retry) })
            }
        }
        state.pinned?.let { pinned ->
            item(key = KEY_PINNED, contentType = KEY_PINNED) {
                SpiralFeedPostCard(
                    post = pinned,
                    now = now,
                    style = FeedPostCardStyle.Pinned,
                    pages = state.pages,
                    isRevealed = pinned.id in state.revealed,
                    onAction = { onCard(pinned.id, it) },
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
        if (state.isEmpty) {
            item(key = KEY_EMPTY, contentType = KEY_EMPTY) {
                EmptyMessage()
            }
        }
        items(state.items, key = { it.key }, contentType = { it.contentType }) { item ->
            Column {
                when (item) {
                    is FeedLatestItem.Pending -> SpiralFeedPendingPostRow(
                        pending = item.post,
                        ownUser = state.ownUser,
                        // Refused for the rules: the composer, with the same text and key, asks for them first (W12 § 4).
                        onRetry = {
                            if (item.post.error is FeedError.RulesNotAccepted) {
                                onOpen(FeedTarget.Composer)
                            } else {
                                state.eventSink(FeedLatestEvent.RetryPost(item.key))
                            }
                        },
                        onDiscard = { state.eventSink(FeedLatestEvent.DiscardPost(item.key)) },
                    )
                    is FeedLatestItem.Post -> SpiralFeedPostCard(
                        post = item.post,
                        now = now,
                        pages = state.pages,
                        isRevealed = item.post.id in state.revealed,
                        onAction = { onCard(item.post.id, it) },
                    )
                }
                HorizontalDivider()
            }
        }
        if (!isOffline && state.more != FeedMoreRow.Exhausted) {
            item(key = KEY_MORE, contentType = KEY_MORE) {
                FeedBottomRow(more = state.more, onClick = { state.eventSink(FeedLatestEvent.LoadMore(asked = true)) })
            }
        }
    }
}

private const val KEY_OFFLINE = "offline"
private const val KEY_PINNED = "pinned"
private const val KEY_EMPTY = "empty"
private const val KEY_MORE = "more"

private val FeedLatestItem.contentType: String
    get() = when (this) {
        is FeedLatestItem.Pending -> "pending"
        is FeedLatestItem.Post -> "post"
    }

@Composable
private fun OfflineBanner(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = CompoundIcons.Offline(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(SpiralStrings.screen_feed_offline_banner),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textPrimary,
            )
            OutlinedButton(
                text = stringResource(CommonStrings.action_retry),
                onClick = onRetry,
                size = ButtonSize.Small,
                modifier = Modifier.testTag(TestTags.spiralFeedRetry),
            )
        }
    }
}

@Composable
private fun EmptyMessage() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = CompoundIcons.Compose(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(32.dp),
        )
        Text(
            text = stringResource(SpiralStrings.screen_feed_empty_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(SpiralStrings.screen_feed_empty_message),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

/** «N new posts»: shows them at the top. A filled capsule in the bar, in the title's place. */
@Composable
private fun NewPostsPill(pill: FeedCounts.NewPosts, onClick: () -> Unit) {
    val text = when (pill) {
        is FeedCounts.NewPosts.Count -> pluralStringResource(SpiralPlurals.screen_feed_new_posts, pill.count, pill.count)
        FeedCounts.NewPosts.Many -> stringResource(SpiralStrings.screen_feed_new_posts_many)
    }
    Row(
        modifier = Modifier
            // A 48 dp target round a smaller capsule, as iOS's in its bar
            .minimumInteractiveComponentSize()
            .heightIn(min = 36.dp)
            .background(ElementTheme.colors.bgAccentRest, CircleShape)
            // In the title's place, it is the page's heading while it is there (A6)
            .semantics { heading() }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(TestTags.spiralFeedPill),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(imageVector = CompoundIcons.ArrowUp(), contentDescription = null, tint = ElementTheme.colors.iconOnSolidPrimary, modifier = Modifier.size(16.dp))
        Text(text = text, style = ElementTheme.typography.fontBodyMdMedium, color = ElementTheme.colors.textOnSolidPrimary)
    }
}

/**
 * The person's own avatar at the start of the bar: their posts (AD39). Until that page is built ([onClick] `null`) it keeps its place
 * and is no button.
 */
@Composable
private fun OwnPostsButton(state: FeedLatestState, onClick: (() -> Unit)?) {
    val avatar = @Composable { Avatar(avatarData = state.ownUser.getAvatarData(AvatarSize.CurrentUserTopBar), avatarType = AvatarType.User) }
    if (onClick == null) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .testTag(TestTags.spiralFeedOwnPosts)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) { avatar() }
        return
    }
    val label = stringResource(SpiralStrings.screen_feed_own_posts)
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .testTag(TestTags.spiralFeedOwnPosts)
            .semantics { contentDescription = label },
    ) { avatar() }
}

/** The bell: activity and notices, with their unread count; never a 0, and nothing before the first count. */
@Composable
private fun Bell(count: Int?, onClick: (() -> Unit)?) {
    val label = if (count != null && count > 0) {
        pluralStringResource(SpiralPlurals.a11y_feed_activity_unread, count, count)
    } else {
        stringResource(SpiralStrings.screen_feed_activity_title)
    }
    if (onClick == null) {
        // Until the activity page is built: the count shows, and nothing is a button
        Box(modifier = Modifier.size(48.dp).testTag(TestTags.spiralFeedBell), contentAlignment = Alignment.Center) {
            BellGlyph(count = count, label = label)
        }
        return
    }
    IconButton(onClick = onClick, modifier = Modifier.testTag(TestTags.spiralFeedBell)) {
        BellGlyph(count = count, label = label)
    }
}

/** The bell's count stops growing past this font scale. */
private const val BADGE_MAX_FONT_SCALE = 1.1f

/** The bell and its count, the count inside the button's 40 dp at every font size: never past the bar's edge. */
@Composable
private fun BellGlyph(count: Int?, label: String) {
    Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Icon(imageVector = CompoundIcons.Notifications(), contentDescription = label)
        if (count != null && count > 0) {
            // A badge's text grows only so far, as Material's and iOS's: it stays a corner of the bell, which stays a bell
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(BADGE_MAX_FONT_SCALE))) {
                CounterAtom(
                    count = count,
                    isCritical = true,
                    // In the corner of the button's 48 dp, clear of the glyph's middle
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .wrapContentSize(align = Alignment.TopEnd, unbounded = true)
                        .offset(x = 4.dp, y = (-4).dp)
                        .testTag(TestTags.spiralFeedBellCount),
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralFeedLatestViewPreview(@PreviewParameter(FeedLatestStatePreviewParam::class) state: FeedLatestState) = ElementPreview {
    val padding = lazyColumnContentPadding
    SpiralFeedLatestView(
        state = state,
        scope = object : HomeTabScope {
            override val bottomBarPadding: PaddingValues = padding
            override val reselections: Flow<Unit> = emptyFlow()
            override fun open(route: HomeRoute) = Unit
        },
        onOpen = {},
        fixedNow = PREVIEW_NOW,
    )
}
