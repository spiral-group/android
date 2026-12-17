/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedBottomRow
import io.element.android.features.feed.impl.components.FeedEmptyState
import io.element.android.features.feed.impl.components.FeedSyncCapsule
import io.element.android.features.feed.impl.components.FeedTimeWords
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.SpiralFeedNoticeLines
import io.element.android.features.feed.impl.components.currentLocale
import io.element.android.features.feed.impl.components.rememberFeedNow
import io.element.android.libraries.designsystem.atomic.atoms.UnreadIndicatorAtom
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.rules.FeedNoticeContent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlin.time.Instant

/** The rows before the end at which the next page is asked for. */
private const val PREFETCH_ROWS = 5

/**
 * «From Spiral» (W12 § 6.8): each notice's title and time, what it says at once, its reasons behind «Why?», and «View post» when it is
 * about a post. These are the legal statements (DSA Art. 17): every line the notice has is drawn, in its own words.
 */
@Composable
fun SpiralFeedNoticesView(
    state: FeedNoticesState,
    onBack: () -> Unit,
    onOpen: (FeedTarget) -> Unit,
    modifier: Modifier = Modifier,
    fixedNow: Instant? = null,
    /** The session's snackbars, placed by the page (FeedPageSnackbars). */
    snackbarHost: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_feed_from_spiral_title),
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
                FeedNoticesContent.Loading -> NoticesPlaceholders()
                FeedNoticesContent.Unavailable -> FeedEmptyState(
                    icon = CompoundIcons.Offline(),
                    title = stringResource(SpiralStrings.screen_feed_unavailable_title),
                    message = stringResource(SpiralStrings.screen_feed_unavailable_message),
                    contentPadding = PaddingValues(),
                    onRetry = { state.eventSink(FeedNoticesEvent.Retry) },
                )
                FeedNoticesContent.Failed -> FeedEmptyState(
                    icon = CompoundIcons.Error(),
                    title = stringResource(SpiralStrings.screen_feed_notices_load_failed_title),
                    message = stringResource(SpiralStrings.screen_feed_load_failed_message),
                    contentPadding = PaddingValues(),
                    onRetry = { state.eventSink(FeedNoticesEvent.Retry) },
                )
                is FeedNoticesContent.Shown -> if (content.isEmpty) {
                    FeedEmptyState(
                        icon = CompoundIcons.Notifications(),
                        title = stringResource(SpiralStrings.screen_feed_notices_empty_title),
                        message = stringResource(SpiralStrings.screen_feed_notices_empty_message),
                        contentPadding = PaddingValues(),
                        onRetry = null,
                    )
                } else {
                    NoticesList(state = state, now = rememberFeedNow(fixedNow), onOpen = onOpen)
                }
            }
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) { FeedSyncCapsule(line = state.line) }
        }
    }
}

@Composable
private fun NoticesList(state: FeedNoticesState, now: Instant, onOpen: (FeedTarget) -> Unit) {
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
            .collect { latestState.eventSink(FeedNoticesEvent.LoadMore(asked = false)) }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralFeedNoticesList),
    ) {
        items(state.notices, key = { it.id }, contentType = { "notice" }) { notice ->
            // Read once it is on screen; an unread one that failed is tried again at its next appearance
            if (!notice.isRead) LaunchedEffect(notice.id) { state.eventSink(FeedNoticesEvent.Appeared(notice.id)) }
            NoticeRow(
                notice = notice,
                now = now,
                onViewPost = { postId: String -> onOpen(FeedTarget.Post(postId)) }.takeIf { state.pages.post },
            )
            HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
        }
        if (state.more != FeedMoreRow.Exhausted) {
            item(key = KEY_MORE) {
                FeedBottomRow(more = state.more, onClick = { state.eventSink(FeedNoticesEvent.LoadMore(asked = true)) })
            }
        }
    }
}

/** Four notices' worth of rows while the first page is read (W12 § 6.8): a title, its time and a line. */
@Composable
private fun NoticesPlaceholders() {
    Column(modifier = Modifier.fillMaxSize().testTag(TestTags.spiralFeedNoticesPlaceholders)) {
        repeat(PLACEHOLDER_ROWS) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(modifier = Modifier.weight(1f).height(18.dp).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
                    Box(modifier = Modifier.width(48.dp).height(12.dp).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
                }
                Box(modifier = Modifier.fillMaxWidth(0.6f).height(14.dp).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
            }
            HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
        }
    }
}

@Composable
private fun NoticeRow(notice: FeedNotice, now: Instant, onViewPost: ((String) -> Unit)?) {
    val content = remember(notice) { FeedNoticeContent.of(notice) }
    val resources = LocalResources.current
    val locale = currentLocale()
    var isOpen by rememberSaveable(notice.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 12.dp, end = 16.dp)
            .testTag(TestTags.spiralFeedNotice),
    ) {
        Box(modifier = Modifier.size(width = 16.dp, height = 24.dp), contentAlignment = Alignment.Center) {
            if (!notice.isRead) {
                UnreadIndicatorAtom(count = 0L, dotIndicatorSize = 8.dp, contentDescription = stringResource(SpiralStrings.a11y_feed_notice_unread))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(content.title.words),
                    style = ElementTheme.typography.fontBodyLgRegular.let { if (!notice.isRead) it.copy(fontWeight = FontWeight.SemiBold) else it },
                    color = ElementTheme.colors.textPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                Text(
                    text = remember(notice.createdAt, now, locale, resources) { FeedTimeWords.shown(resources, notice.createdAt, now, locale) },
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (content.summary.isNotEmpty()) SpiralFeedNoticeLines(lines = content.summary.toImmutableList())
            if (content.reasons.isNotEmpty()) {
                val stateWords = stringResource(if (isOpen) SpiralStrings.a11y_feed_expanded else SpiralStrings.a11y_feed_collapsed)
                TextButton(
                    text = stringResource(SpiralStrings.screen_feed_notice_why),
                    onClick = { isOpen = !isOpen },
                    size = ButtonSize.Small,
                    modifier = Modifier.semantics { stateDescription = stateWords },
                )
                if (isOpen) SpiralFeedNoticeLines(lines = content.reasons.toImmutableList())
            }
            val postId = content.postId
            if (postId != null && onViewPost != null) {
                OutlinedButton(
                    text = stringResource(SpiralStrings.screen_feed_notice_view_post),
                    onClick = { onViewPost(postId) },
                    size = ButtonSize.Small,
                    modifier = Modifier.testTag(TestTags.spiralFeedNoticeViewPost),
                )
            }
        }
    }
}

/** A notice's title by its kind; a kind newer than this build asks to update. */
internal val FeedNoticeContent.Title.words: Int
    get() = when (this) {
        FeedNoticeContent.Title.Unsupported -> SpiralStrings.screen_feed_notice_unsupported
        FeedNoticeContent.Title.ReportReceived -> SpiralStrings.screen_feed_notice_report_received_title
        FeedNoticeContent.Title.ReportDecided -> SpiralStrings.screen_feed_notice_report_decided_title
        FeedNoticeContent.Title.HeldPost -> SpiralStrings.screen_feed_notice_held_post_title
        FeedNoticeContent.Title.HeldComment -> SpiralStrings.screen_feed_notice_held_comment_title
        FeedNoticeContent.Title.RemovedPost -> SpiralStrings.screen_feed_notice_removed_post_title
        FeedNoticeContent.Title.RemovedComment -> SpiralStrings.screen_feed_notice_removed_comment_title
        FeedNoticeContent.Title.RestoredPost -> SpiralStrings.screen_feed_notice_restored_post_title
        FeedNoticeContent.Title.RestoredComment -> SpiralStrings.screen_feed_notice_restored_comment_title
        FeedNoticeContent.Title.SensitivePost -> SpiralStrings.screen_feed_notice_sensitive_post_title
        FeedNoticeContent.Title.SensitiveComment -> SpiralStrings.screen_feed_notice_sensitive_comment_title
        FeedNoticeContent.Title.Suspended -> SpiralStrings.screen_feed_notice_suspended_title
        FeedNoticeContent.Title.Unsuspended -> SpiralStrings.screen_feed_notice_unsuspended_title
        FeedNoticeContent.Title.Limited -> SpiralStrings.screen_feed_notice_limited_title
    }

private const val KEY_MORE = "more"
private const val PLACEHOLDER_ROWS = 4

@PreviewsDayNight
@Composable
internal fun SpiralFeedNoticesViewPreview(@PreviewParameter(FeedNoticesStatePreviewParam::class) state: FeedNoticesState) = ElementPreview {
    SpiralFeedNoticesView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW)
}
