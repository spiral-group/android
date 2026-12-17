/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedBottomRow
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedEmptyState
import io.element.android.features.feed.impl.components.FeedLinkRouting
import io.element.android.features.feed.impl.components.FeedSyncCapsule
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.SpiralFeedPostCard
import io.element.android.features.feed.impl.components.SpiralFeedPostPlaceholders
import io.element.android.features.feed.impl.components.rememberFeedLinkOpener
import io.element.android.features.feed.impl.components.rememberFeedNow
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.aliasScreenTitle
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.matrix.ui.components.forMatrixIdIfOne
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlin.time.Instant
import io.element.android.features.userprofile.shared.R as UserProfileR

/** The rows before the end at which the next page is asked for. */
private const val PREFETCH_ROWS = 5

/**
 * An author's page (W12 § 6.6): a band of their avatar's colours, the avatar, Message and "…", the name, the Matrix ID unless the name
 * is withheld, Spiral's label, the bio as plain text; then their posts. The name goes into the bar once the header has scrolled away.
 */
@Composable
fun SpiralFeedAuthorView(
    state: FeedAuthorState,
    onBack: () -> Unit,
    onOpen: (FeedTarget) -> Unit,
    modifier: Modifier = Modifier,
    fixedNow: Instant? = null,
    /** Where a person or room link opens; without it, the app's handler (previews). */
    linkRouting: FeedLinkRouting? = null,
    /** The session's snackbars, placed by the page (FeedPageSnackbars). */
    snackbarHost: @Composable () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val isHeaderGone by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = {
                    // The titleStr overload's text, with an ID that stands in for a name laid out left to right in RTL
                    val title = if (isHeaderGone || state.isOwn) state.title() else ""
                    Text(
                        text = title,
                        modifier = Modifier.semantics { heading() },
                        style = ElementTheme.typography.aliasScreenTitle.forMatrixIdIfOne(title),
                    )
                },
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AuthorList(state = state, listState = listState, onOpen = onOpen, now = rememberFeedNow(fixedNow), linkRouting = linkRouting)
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) {
                FeedSyncCapsule(line = state.line)
            }
        }
    }
    if (state.isBlocking || state.isOpeningChat) ProgressDialog()
    Dialog(state = state)
}

@Composable
private fun FeedAuthorState.title(): String = when {
    isOwn -> stringResource(SpiralStrings.screen_feed_own_posts)
    header == null -> ""
    header.isNameWithheld -> stringResource(SpiralStrings.screen_feed_author_withheld_name)
    else -> header.name ?: header.userId
}

@Composable
private fun AuthorList(state: FeedAuthorState, listState: LazyListState, onOpen: (FeedTarget) -> Unit, now: Instant, linkRouting: FeedLinkRouting?) {
    // W12 § 9: a person or room link opens in the app
    val openLink = rememberFeedLinkOpener(linkRouting)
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
                FeedCardAction.OpenAuthor -> Unit
                FeedCardAction.Like, FeedCardAction.Hide, FeedCardAction.Reveal -> latestState.eventSink(FeedAuthorEvent.Card(postId, action))
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            latestState.content is FeedAuthorContent.Posts && info.totalItemsCount > 0 &&
                last >= info.totalItemsCount - PREFETCH_ROWS && latestState.more == FeedMoreRow.Idle
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { latestState.eventSink(FeedAuthorEvent.LoadMore(asked = false)) }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralFeedAuthorPage),
    ) {
        item(key = KEY_HEADER, contentType = KEY_HEADER) {
            Header(
                state = state,
                // A person may be reported where the page is built, as they can be blocked: never oneself or Spiral's account
                onReport = { userId: String -> latestOnOpen(FeedTarget.Report(FeedReportSubject.Author(userId))) }
                    .takeIf { state.pages.report && state.canBlock },
            )
            HorizontalDivider()
        }
        when (state.content) {
            FeedAuthorContent.Loading -> item(key = KEY_STATE, contentType = KEY_STATE) {
                SpiralFeedPostPlaceholders(showsPinned = false, contentPadding = PaddingValues(), count = 2, modifier = Modifier.height(400.dp))
            }
            FeedAuthorContent.NotAvailable -> item(key = KEY_STATE, contentType = KEY_STATE) { Line(SpiralStrings.screen_feed_author_not_available) }
            FeedAuthorContent.Unavailable -> item(key = KEY_STATE, contentType = KEY_STATE) {
                Box(modifier = Modifier.height(360.dp)) {
                    FeedEmptyState(
                        icon = CompoundIcons.Offline(),
                        title = stringResource(SpiralStrings.screen_feed_unavailable_title),
                        message = stringResource(SpiralStrings.screen_feed_unavailable_message),
                        contentPadding = PaddingValues(),
                        onRetry = { state.eventSink(FeedAuthorEvent.Retry) },
                    )
                }
            }
            FeedAuthorContent.Failed -> item(key = KEY_STATE, contentType = KEY_STATE) {
                Box(modifier = Modifier.height(360.dp)) {
                    FeedEmptyState(
                        icon = CompoundIcons.Error(),
                        title = stringResource(SpiralStrings.screen_feed_author_posts_load_failed),
                        message = stringResource(SpiralStrings.screen_feed_load_failed_message),
                        contentPadding = PaddingValues(),
                        onRetry = { state.eventSink(FeedAuthorEvent.Retry) },
                    )
                }
            }
            is FeedAuthorContent.Posts -> {
                if (state.isBlocked) {
                    item(key = KEY_STATE, contentType = KEY_STATE) { Line(SpiralStrings.screen_feed_author_blocked) }
                } else if (state.content.isEmpty) {
                    item(key = KEY_STATE, contentType = KEY_STATE) { Line(SpiralStrings.screen_feed_author_no_posts) }
                }
                items(state.posts, key = { it.id }, contentType = { KEY_POST }) { post ->
                    SpiralFeedPostCard(
                        post = post,
                        now = now,
                        pages = state.pages,
                        isRevealed = post.id in state.revealed,
                        onAction = { onCard(post.id, it) },
                    )
                    HorizontalDivider()
                }
                if (!state.isBlocked && state.more != FeedMoreRow.Exhausted) {
                    item(key = KEY_MORE, contentType = KEY_MORE) {
                        FeedBottomRow(more = state.more, onClick = { state.eventSink(FeedAuthorEvent.LoadMore(asked = true)) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Line(text: Int) {
    Text(
        text = stringResource(text),
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
private fun Header(state: FeedAuthorState, onReport: ((String) -> Unit)?) {
    val header = state.header
    // The monogram's own colours (decision 328: one for every person), so the band matches the avatar as on iOS
    val bandTop = ElementTheme.spiralColors.avatarMonogramTop
    val bandBottom = ElementTheme.spiralColors.avatarMonogramBottom
    Column(modifier = Modifier.fillMaxWidth()) {
        // The avatar stands half on the band: the row starts above the band's end, and the layout keeps its real height.
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BAND_HEIGHT)
                    .background(Brush.verticalGradient(listOf(bandTop.copy(alpha = BAND_ALPHA), bandBottom.copy(alpha = BAND_ALPHA)))),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = BAND_HEIGHT - AVATAR_OVERLAP),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(modifier = Modifier.border(4.dp, ElementTheme.colors.bgCanvasDefault, CircleShape)) {
                    Avatar(
                        avatarData = AvatarData(
                            id = header?.userId.orEmpty(),
                            name = header?.name?.takeUnless { header.isNameWithheld },
                            url = header?.avatarUrl,
                            size = AvatarSize.UserHeader,
                        ),
                        avatarType = AvatarType.User,
                        modifier = Modifier.padding(4.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.canMessage) {
                        Button(
                            text = stringResource(CommonStrings.action_message),
                            onClick = { state.eventSink(FeedAuthorEvent.Message) },
                            size = ButtonSize.Medium,
                            modifier = Modifier.testTag(TestTags.spiralFeedAuthorMessage),
                        )
                    }
                    if (state.canBlock) {
                        AuthorMenu(
                            isBlocked = state.isBlocked,
                            eventSink = state.eventSink,
                            onReport = onReport?.let { report -> state.header?.userId?.let { userId -> { report(userId) } } },
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val name = when {
                    header == null -> ""
                    header.isNameWithheld -> stringResource(SpiralStrings.screen_feed_author_withheld_name)
                    else -> header.name ?: header.userId
                }
                Text(
                    text = name,
                    style = ElementTheme.typography.fontHeadingMdBold.forMatrixIdIfOne(name), // without a name, the ID left to right in RTL
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .semantics { heading() },
                )
                if (header?.isOfficial == true) {
                    Icon(
                        imageVector = CompoundIcons.Verified(),
                        contentDescription = null,
                        tint = ElementTheme.colors.iconAccentPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(SpiralStrings.screen_feed_official_label),
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
            header?.takeUnless { it.isNameWithheld }?.let {
                Text(text = it.userId, style = ElementTheme.typography.fontBodyMdRegular.forMatrixId(), color = ElementTheme.colors.textSecondary)
            }
            header?.bio?.takeUnless { header.isNameWithheld }?.let {
                // Plain text: its links aren't links (W12 § 6.6).
                Text(
                    text = it,
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textPrimary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

private val BAND_HEIGHT = 120.dp
private val AVATAR_OVERLAP = 48.dp
private const val BAND_ALPHA = 0.5f

@Composable
private fun AuthorMenu(isBlocked: Boolean, eventSink: (FeedAuthorEvent) -> Unit, onReport: (() -> Unit)?) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { isExpanded = true },
            modifier = Modifier.background(ElementTheme.colors.bgSubtleSecondary, CircleShape),
        ) {
            Icon(imageVector = CompoundIcons.OverflowHorizontal(), contentDescription = stringResource(CommonStrings.a11y_user_menu))
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            // Report, then Block or Unblock (W12 § 6.6, § 6.9).
            onReport?.let { report ->
                DropdownMenuItem(
                    text = { Text(stringResource(SpiralStrings.screen_feed_report_author_title)) },
                    onClick = {
                        isExpanded = false
                        report()
                    },
                    leadingIcon = { Icon(imageVector = CompoundIcons.ChatProblem(), contentDescription = null) },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(stringResource(if (isBlocked) UserProfileR.string.screen_dm_details_unblock_user else SpiralStrings.screen_feed_author_block))
                },
                onClick = {
                    isExpanded = false
                    eventSink(if (isBlocked) FeedAuthorEvent.Unblock else FeedAuthorEvent.Block)
                },
                leadingIcon = { Icon(imageVector = CompoundIcons.Block(), contentDescription = null) },
            )
        }
    }
}

@Composable
private fun Dialog(state: FeedAuthorState) {
    val name = state.header?.let { if (it.isNameWithheld) null else it.name } ?: state.header?.userId.orEmpty()
    val dismiss = { state.eventSink(FeedAuthorEvent.DismissDialog) }
    when (state.dialog) {
        FeedAuthorDialog.ConfirmStartChat -> ConfirmationDialog(
            content = stringResource(SpiralStrings.screen_feed_author_start_chat_title, name),
            submitText = stringResource(CommonStrings.action_start_chat),
            onSubmitClick = { state.eventSink(FeedAuthorEvent.ConfirmStartChat) },
            onDismiss = dismiss,
        )
        FeedAuthorDialog.ChatFailed -> ErrorDialog(content = stringResource(SpiralStrings.screen_feed_author_chat_failed), onSubmit = dismiss)
        FeedAuthorDialog.ConfirmBlock -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_feed_author_block_title, name),
            content = stringResource(SpiralStrings.screen_feed_author_block_message),
            submitText = stringResource(SpiralStrings.screen_feed_author_block),
            destructiveSubmit = true,
            onSubmitClick = { state.eventSink(FeedAuthorEvent.ConfirmBlock) },
            onDismiss = dismiss,
        )
        FeedAuthorDialog.BlockFailed -> ErrorDialog(content = stringResource(SpiralStrings.screen_feed_author_block_failed), onSubmit = dismiss)
        FeedAuthorDialog.ConfirmUnblock -> ConfirmationDialog(
            title = stringResource(UserProfileR.string.screen_dm_details_unblock_user),
            content = stringResource(UserProfileR.string.screen_dm_details_unblock_alert_description),
            submitText = stringResource(UserProfileR.string.screen_dm_details_unblock_alert_action),
            onSubmitClick = { state.eventSink(FeedAuthorEvent.ConfirmUnblock) },
            onDismiss = dismiss,
        )
        FeedAuthorDialog.UnblockFailed -> ErrorDialog(
            title = stringResource(CommonStrings.common_error),
            content = stringResource(CommonStrings.error_unknown),
            onSubmit = dismiss,
        )
        null -> Unit
    }
}

private const val KEY_HEADER = "header"
private const val KEY_STATE = "state"
private const val KEY_POST = "post"
private const val KEY_MORE = "more"

@PreviewsDayNight
@Composable
internal fun SpiralFeedAuthorViewPreview(@PreviewParameter(FeedAuthorStatePreviewParam::class) state: FeedAuthorState) = ElementPreview {
    SpiralFeedAuthorView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW)
}
