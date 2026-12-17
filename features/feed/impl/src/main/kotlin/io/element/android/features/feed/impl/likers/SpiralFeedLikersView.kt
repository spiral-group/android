/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedBottomRow
import io.element.android.features.feed.impl.components.FeedEmptyState
import io.element.android.features.feed.impl.post.toRef
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.feed.api.model.FeedLiker
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** The rows before the end at which the next page is asked for. */
private const val PREFETCH_ROWS = 5

/** Who liked a post (W12 § 6.7): name, seal, the Matrix ID unless the name is withheld; a row opens the person's page. */
@Composable
fun SpiralFeedLikersView(
    state: FeedLikersState,
    onBack: () -> Unit,
    onOpen: (FeedTarget) -> Unit,
    modifier: Modifier = Modifier,
    /** The session's snackbars, placed by the page (FeedPageSnackbars). */
    snackbarHost: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_feed_likers_title),
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val content = state.content) {
                FeedLikersContent.Loading -> Unit
                FeedLikersContent.NotAvailable -> FeedEmptyState(
                    icon = CompoundIcons.VisibilityOff(),
                    title = stringResource(SpiralStrings.screen_feed_post_not_available_title),
                    message = stringResource(SpiralStrings.screen_feed_post_not_available_message),
                    contentPadding = PaddingValues(),
                    onRetry = null,
                )
                FeedLikersContent.Unavailable -> FeedEmptyState(
                    icon = CompoundIcons.Offline(),
                    title = stringResource(SpiralStrings.screen_feed_unavailable_title),
                    message = stringResource(SpiralStrings.screen_feed_unavailable_message),
                    contentPadding = PaddingValues(),
                    onRetry = { state.eventSink(FeedLikersEvent.Retry) },
                )
                FeedLikersContent.Failed -> FeedEmptyState(
                    icon = CompoundIcons.Error(),
                    title = stringResource(SpiralStrings.screen_feed_likers_load_failed_title),
                    message = stringResource(SpiralStrings.screen_feed_load_failed_message),
                    contentPadding = PaddingValues(),
                    onRetry = { state.eventSink(FeedLikersEvent.Retry) },
                )
                is FeedLikersContent.Shown -> if (content.isEmpty) {
                    FeedEmptyState(
                        icon = CompoundIcons.Favourite(),
                        title = stringResource(SpiralStrings.screen_feed_likers_empty_title),
                        message = stringResource(SpiralStrings.screen_feed_likers_empty_message),
                        contentPadding = PaddingValues(),
                        onRetry = null,
                    )
                } else {
                    LikersList(state = state, onOpen = onOpen)
                }
            }
        }
    }
}

@Composable
private fun LikersList(state: FeedLikersState, onOpen: (FeedTarget) -> Unit) {
    val listState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - PREFETCH_ROWS && latestState.more == FeedMoreRow.Idle
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { latestState.eventSink(FeedLikersEvent.LoadMore(asked = false)) }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralFeedLikersList),
    ) {
        items(state.likers, key = { it.author.userId }) { liker ->
            LikerRow(liker = liker, onClick = { onOpen(FeedTarget.Author(liker.author.userId, liker.author.toRef())) })
            HorizontalDivider(modifier = Modifier.padding(start = 60.dp))
        }
        if (state.more != FeedMoreRow.Exhausted) {
            item(key = KEY_MORE) {
                FeedBottomRow(more = state.more, onClick = { state.eventSink(FeedLikersEvent.LoadMore(asked = true)) })
            }
        }
    }
}

@Composable
private fun LikerRow(liker: FeedLiker, onClick: () -> Unit) {
    val author = liker.author
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(
            avatarData = AvatarData(
                id = author.userId,
                name = author.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name),
                url = author.avatarUrl,
                size = AvatarSize.UserListItem,
            ),
            avatarType = AvatarType.User,
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = author.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (author.isOfficial) {
                    Icon(
                        imageVector = CompoundIcons.Verified(),
                        contentDescription = null,
                        tint = ElementTheme.colors.iconAccentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(SpiralStrings.screen_feed_official_label),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
            author.shownUserId?.let {
                Text(
                    text = it,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val KEY_MORE = "more"

@PreviewsDayNight
@Composable
internal fun SpiralFeedLikersViewPreview(@PreviewParameter(FeedLikersStatePreviewParam::class) state: FeedLikersState) = ElementPreview {
    SpiralFeedLikersView(state = state, onBack = {}, onOpen = {})
}
