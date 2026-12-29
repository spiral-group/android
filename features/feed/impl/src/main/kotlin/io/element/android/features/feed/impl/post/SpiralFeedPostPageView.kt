/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.feed.api.FeedAuthorRef
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedBottomRow
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedEmptyState
import io.element.android.features.feed.impl.components.FeedLinkRouting
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.FeedPostCardStyle
import io.element.android.features.feed.impl.components.FeedSyncCapsule
import io.element.android.features.feed.impl.components.NoticeBox
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.SpiralFeedCommentRow
import io.element.android.features.feed.impl.components.SpiralFeedNoticeLines
import io.element.android.features.feed.impl.components.SpiralFeedPendingCommentRow
import io.element.android.features.feed.impl.components.SpiralFeedPostCard
import io.element.android.features.feed.impl.components.SpiralFeedPostPlaceholders
import io.element.android.features.feed.impl.components.rememberDraftFieldValue
import io.element.android.features.feed.impl.components.rememberFeedLinkOpener
import io.element.android.features.feed.impl.components.rememberFeedNow
import io.element.android.features.feed.impl.components.text
import io.element.android.features.feed.impl.composer.SpiralFeedRulesSheet
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedTextCounter
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * A post on its own page (W12 § 6.3): the boxes that say why, the opened card, its comments and the field. A failed read is its error
 * with Retry, never an empty page; nothing that loads later moves what is read. [onOpen] opens another of the Feed's pages over this one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpiralFeedPostPageView(
    state: FeedPostPageState,
    onBack: () -> Unit,
    onOpen: (FeedTarget) -> Unit,
    modifier: Modifier = Modifier,
    fixedNow: Instant? = null,
    /** Where a person or room link opens; without it, the app's handler (previews). */
    linkRouting: FeedLinkRouting? = null,
    /** The session's snackbars, placed by the page (FeedPageSnackbars). */
    snackbarHost: @Composable () -> Unit = {},
) {
    val fieldFocus = remember { FocusRequester() }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_feed_post_title),
                navigationIcon = { BackButton(onClick = onBack) },
                actions = {
                    PostMenu(
                        items = state.menu,
                        onClick = { item ->
                            val post = (state.content as? FeedPostContent.Shown)?.post
                            if (item == FeedPostMenuItem.Report && post != null) {
                                onOpen(FeedTarget.Report(FeedReportSubject.Post(post.id)))
                            } else {
                                state.eventSink(FeedPostEvent.Menu(item))
                            }
                        },
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                when (state.content) {
                    FeedPostContent.Loading -> SpiralFeedPostPlaceholders(showsPinned = false, contentPadding = PaddingValues(), count = 1)
                    FeedPostContent.NotAvailable -> NotAvailable()
                    FeedPostContent.Unavailable -> FeedEmptyState(
                        icon = CompoundIcons.Offline(),
                        title = stringResource(SpiralStrings.screen_feed_unavailable_title),
                        message = stringResource(SpiralStrings.screen_feed_unavailable_message),
                        contentPadding = PaddingValues(),
                        onRetry = { state.eventSink(FeedPostEvent.Retry) },
                    )
                    FeedPostContent.Failed -> FeedEmptyState(
                        icon = CompoundIcons.Error(),
                        title = stringResource(SpiralStrings.screen_feed_post_load_failed_title),
                        message = stringResource(SpiralStrings.screen_feed_load_failed_message),
                        contentPadding = PaddingValues(),
                        onRetry = { state.eventSink(FeedPostEvent.Retry) },
                    )
                    is FeedPostContent.Shown -> PostList(
                        state = state,
                        post = state.content.post,
                        now = rememberFeedNow(fixedNow),
                        onOpen = onOpen,
                        onComment = { fieldFocus.requestFocus() },
                        linkRouting = linkRouting,
                    )
                }
                Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) {
                    FeedSyncCapsule(line = state.line)
                }
                // Over the comment field and the keyboard, never over what is typed
                Box(modifier = Modifier.align(Alignment.BottomCenter)) { snackbarHost() }
            }
            // Only where a comment can be posted: never over a post that isn't shown
            state.field?.takeIf { state.content is FeedPostContent.Shown }?.let {
                CommentField(field = it, focusRequester = fieldFocus, eventSink = state.eventSink)
            }
        }
    }
    Progress(state.progress)
    state.rules?.let { rules ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !rules.isAccepting })
        ModalBottomSheet(onDismissRequest = { state.eventSink(FeedPostEvent.DeclineRules) }, scrollable = true, sheetState = sheetState) {
            SpiralFeedRulesSheet(
                rules = rules,
                onAgree = { state.eventSink(FeedPostEvent.AgreeToRules) },
                onDecline = { state.eventSink(FeedPostEvent.DeclineRules) },
                agreeText = SpiralStrings.screen_feed_rules_agree_comment,
            )
        }
    }
    Dialog(dialog = state.dialog, eventSink = state.eventSink)
}

@Composable
private fun PostList(
    state: FeedPostPageState,
    post: FeedPost,
    now: Instant,
    onOpen: (FeedTarget) -> Unit,
    onComment: () -> Unit,
    linkRouting: FeedLinkRouting?,
) {
    // W12 § 9: a person or room link opens in the app
    val openLink = rememberFeedLinkOpener(linkRouting)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val eventSink by rememberUpdatedState(state.eventSink)
    val onCard: (FeedCardAction) -> Unit = remember(openLink, post.author, post.id) {
        { action ->
            when (action) {
                FeedCardAction.OpenAuthor -> latestOnOpen(FeedTarget.Author(post.author.userId, post.author.toRef()))
                FeedCardAction.OpenLikers -> latestOnOpen(FeedTarget.Likers(post.id))
                FeedCardAction.Share -> latestOnOpen(FeedTarget.Share(post.id))
                FeedCardAction.Report -> latestOnOpen(FeedTarget.Report(FeedReportSubject.Post(post.id)))
                FeedCardAction.Comment -> onComment()
                is FeedCardAction.OpenLink -> openLink(action.url)
                FeedCardAction.OpenPost -> Unit
                FeedCardAction.Like, FeedCardAction.Hide, FeedCardAction.Reveal -> eventSink(FeedPostEvent.Card(action))
            }
        }
    }
    val listState = rememberLazyListState()
    FocusedComment(state = state, post = post, listState = listState)
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralFeedPostPage),
    ) {
        if (post.isHidden) {
            item(key = KEY_HIDDEN, contentType = KEY_HIDDEN) {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    NoticeWithAction(
                        text = stringResource(SpiralStrings.screen_feed_hidden_notice),
                        action = stringResource(SpiralStrings.screen_feed_unhide_action),
                        onAction = { state.eventSink(FeedPostEvent.Unhide) },
                    )
                }
            }
        }
        state.banner?.let { banner ->
            item(key = KEY_BANNER, contentType = KEY_BANNER) {
                Banner(banner = banner, eventSink = state.eventSink, onOpenNotices = { onOpen(FeedTarget.Notices) }.takeIf { state.pages.notices })
            }
        }
        item(key = post.id, contentType = KEY_POST) {
            SpiralFeedPostCard(
                post = post,
                now = now,
                pages = state.pages,
                onAction = onCard,
                style = FeedPostCardStyle.Opened,
                isRevealed = post.id in state.revealed,
            )
            HorizontalDivider()
        }
        state.comments?.let { comments ->
            comments(comments = comments, state = state, now = now, onComment = onComment, onOpenLink = openLink, onOpen = { latestOnOpen(it) })
        }
    }
}

/** Someone else's visible comment, where the report's page is built (W12 § 6.9). */
internal fun FeedComment.isReportable(pages: FeedPages): Boolean = pages.report && !isAuthor && state == FeedCommentState.Visible

/**
 * The comment an activity row is about, scrolled to once its row is there (W12 § 6.7; iOS's `focusedCommentID`). The rows before the
 * comments are counted as [PostList] lays them out. A comment beyond the first page isn't read for (W12 § 12.4): the post opens at its top.
 */
@Composable
private fun FocusedComment(state: FeedPostPageState, post: FeedPost, listState: LazyListState) {
    val focused = state.focusedCommentId ?: return
    val shown = state.commentItems.filterIsInstance<FeedCommentItem.Comment>()
    val position = shown.indexOfFirst { it.comment.id == focused }
    val comments = state.comments as? FeedCommentsContent.Shown
    val latestEventSink by rememberUpdatedState(state.eventSink)
    LaunchedEffect(focused, position, comments) {
        if (comments == null || position < 0) return@LaunchedEffect
        val before = listOf(
            post.isHidden,
            state.banner != null,
            // The post and the comments' heading
            true,
            true,
            comments.isOffForAuthor,
            comments.isEmpty && state.commentItems.isEmpty(),
        ).count { it }
        listState.scrollToItem(before + position)
        latestEventSink(FeedPostEvent.FocusedCommentShown)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.comments(
    comments: FeedCommentsContent,
    state: FeedPostPageState,
    now: Instant,
    onComment: () -> Unit,
    onOpenLink: (String) -> Unit,
    onOpen: (FeedTarget) -> Unit,
) {
    item(key = KEY_COMMENTS_TITLE, contentType = KEY_COMMENTS_TITLE) {
        Text(
            text = stringResource(SpiralStrings.screen_feed_comments_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 16.dp)
                .semantics { heading() },
        )
    }
    when (comments) {
        // Under its heading, as iOS: nothing else is read or offered
        FeedCommentsContent.Off -> {
            item(key = KEY_COMMENTS_STATE, contentType = KEY_COMMENTS_STATE) { CommentsLine(SpiralStrings.screen_feed_comments_off) }
            return
        }
        FeedCommentsContent.Loading -> item(key = KEY_COMMENTS_STATE, contentType = KEY_COMMENTS_STATE) {
            SpiralFeedPostPlaceholders(showsPinned = false, contentPadding = PaddingValues(), count = 2, modifier = Modifier.heightIn(max = 400.dp))
        }
        FeedCommentsContent.NotAvailable -> item(key = KEY_COMMENTS_STATE, contentType = KEY_COMMENTS_STATE) {
            CommentsLine(SpiralStrings.screen_feed_comments_not_available)
        }
        FeedCommentsContent.Failed -> item(key = KEY_COMMENTS_STATE, contentType = KEY_COMMENTS_STATE) {
            Box(modifier = Modifier.padding(16.dp)) {
                NoticeWithAction(
                    text = stringResource(SpiralStrings.screen_feed_comments_load_failed),
                    action = stringResource(CommonStrings.action_retry),
                    onAction = { state.eventSink(FeedPostEvent.RetryComments) },
                )
            }
        }
        is FeedCommentsContent.Shown -> {
            if (comments.isOffForAuthor) {
                item(key = KEY_COMMENTS_OFF, contentType = KEY_COMMENTS_STATE) { CommentsLine(SpiralStrings.screen_feed_comments_off_author) }
            }
            if (comments.isEmpty && state.commentItems.isEmpty()) {
                item(key = KEY_COMMENTS_STATE, contentType = KEY_COMMENTS_STATE) { CommentsLine(SpiralStrings.screen_feed_comments_empty) }
            }
        }
    }
    val shown = state.commentItems.filterIsInstance<FeedCommentItem.Comment>()
    items(shown, key = { it.key }, contentType = { KEY_COMMENT }) { item ->
        SpiralFeedCommentRow(
            comment = item.comment,
            now = now,
            isNested = item.isNested,
            replyingTo = item.replyingTo,
            canReply = item.canReply,
            isRevealed = item.comment.id in state.revealed,
            onReveal = { state.eventSink(FeedPostEvent.RevealComment(item.comment.id)) },
            onReply = {
                state.eventSink(FeedPostEvent.ReplyTo(item.comment.id))
                onComment()
            },
            onDelete = { state.eventSink(FeedPostEvent.DeleteComment(item.comment.id)) },
            onOpenLink = onOpenLink,
            // Someone else's visible comment, where the report's page is built
            onReport = { onOpen(FeedTarget.Report(FeedReportSubject.Comment(item.comment.id))) }.takeIf { item.comment.isReportable(state.pages) },
        )
    }
    if (comments is FeedCommentsContent.Shown && state.more != FeedMoreRow.Exhausted) {
        item(key = KEY_MORE, contentType = KEY_MORE) {
            // Never read by itself (W12 § 6.3): the person asks for the next page.
            if (state.more == FeedMoreRow.Idle) {
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp), contentAlignment = Alignment.Center) {
                    TextButton(
                        text = stringResource(SpiralStrings.screen_feed_comments_load_more),
                        onClick = { state.eventSink(FeedPostEvent.LoadMoreComments) },
                        size = ButtonSize.Medium,
                    )
                }
            } else {
                FeedBottomRow(more = state.more, onClick = { state.eventSink(FeedPostEvent.LoadMoreComments) })
            }
        }
    }
    val pending = state.commentItems.filterIsInstance<FeedCommentItem.Pending>()
    items(pending, key = { it.key }, contentType = { KEY_PENDING }) { item ->
        SpiralFeedPendingCommentRow(
            comment = item.comment,
            onRetry = { state.eventSink(FeedPostEvent.RetryComment(item.key)) },
            onDiscard = { state.eventSink(FeedPostEvent.DiscardComment(item.key)) },
        )
    }
}

@Composable
private fun CommentsLine(text: Int) {
    Text(
        text = stringResource(text),
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(16.dp),
    )
}

/** The author's banner: why, the statement behind "Why?", «All notices», and Delete on a held or removed post (W12 § 6.3). */
@Composable
private fun Banner(banner: FeedPostBanner, eventSink: (FeedPostEvent) -> Unit, onOpenNotices: (() -> Unit)?) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.listCard))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = stringResource(banner.kind.text), style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary)
        when (val statement = banner.statement) {
            FeedStatement.Loading -> Unit
            FeedStatement.Failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(SpiralStrings.screen_feed_post_statement_load_failed),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(text = stringResource(CommonStrings.action_retry), onClick = { eventSink(FeedPostEvent.RetryStatement) }, size = ButtonSize.Small)
            }
            is FeedStatement.Found -> {
                statement.content?.let { content ->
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
                }
                // No statement among the latest notices is not "no reasons": the notices page still holds them
                if (onOpenNotices != null) {
                    TextButton(text = stringResource(SpiralStrings.screen_feed_notices_open), onClick = onOpenNotices, size = ButtonSize.Small)
                }
            }
        }
        if (banner.kind.canDelete) {
            TextButton(
                text = stringResource(SpiralStrings.screen_feed_post_delete),
                onClick = { eventSink(FeedPostEvent.DeletePost) },
                size = ButtonSize.Small,
                destructive = true,
            )
        }
    }
}

@Composable
private fun NoticeWithAction(text: String, action: String, onAction: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.block))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = text, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary)
        OutlinedButton(text = action, onClick = onAction, size = ButtonSize.Small)
    }
}

@Composable
private fun NotAvailable() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(imageVector = CompoundIcons.VisibilityOff(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(32.dp))
        Text(
            text = stringResource(SpiralStrings.screen_feed_post_not_available_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(SpiralStrings.screen_feed_post_not_available_message),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun PostMenu(items: ImmutableList<FeedPostMenuItem>, onClick: (FeedPostMenuItem) -> Unit) {
    if (items.isEmpty()) return
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isExpanded = true }, modifier = Modifier.testTag(TestTags.spiralFeedPostMenu)) {
            Icon(imageVector = CompoundIcons.OverflowHorizontal(), contentDescription = stringResource(SpiralStrings.a11y_feed_post_options))
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(stringResource(item.words)) },
                    onClick = {
                        isExpanded = false
                        onClick(item)
                    },
                )
            }
        }
    }
}

private val FeedPostMenuItem.words: Int
    get() = when (this) {
        FeedPostMenuItem.TurnCommentsOff -> SpiralStrings.screen_feed_comments_turn_off
        FeedPostMenuItem.TurnCommentsOn -> SpiralStrings.screen_feed_comments_turn_on
        FeedPostMenuItem.Hide -> SpiralStrings.screen_feed_hide_action
        FeedPostMenuItem.Report -> SpiralStrings.screen_feed_report_post_action
        FeedPostMenuItem.Delete -> SpiralStrings.screen_feed_post_delete
    }

/** The field (W12 § 6.3): 1–5 lines, Send for 1…1,000 code points, the counter from 900, whom it answers, the day's cap. */
@Composable
private fun CommentField(field: FeedCommentField, focusRequester: FocusRequester, eventSink: (FeedPostEvent) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        field.dailyCap?.let { cap ->
            NoticeBox(text = pluralStringResource(SpiralPlurals.screen_feed_comment_daily_cap_notice, cap, cap))
        }
        field.replyTo?.let { reply ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(
                        SpiralStrings.screen_feed_comment_replying_to,
                        reply.author.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name),
                    ),
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { eventSink(FeedPostEvent.CancelReply) }) {
                    Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(SpiralStrings.a11y_feed_cancel_reply))
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.listCard))
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val style = ElementTheme.typography.fontBodyLgRegular.copy(color = ElementTheme.colors.textPrimary)
            val draft = rememberDraftFieldValue(field.text) { eventSink(FeedPostEvent.TextChanged(it)) }
            BasicTextField(
                value = draft.value,
                onValueChange = draft.onValueChange,
                textStyle = style,
                minLines = 1,
                maxLines = 5,
                cursorBrush = SolidColor(ElementTheme.colors.textActionAccent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
                    .focusRequester(focusRequester)
                    .testTag(TestTags.spiralFeedCommentField),
                decorationBox = { inner ->
                    if (field.text.isEmpty()) {
                        Text(text = stringResource(SpiralStrings.screen_feed_comment_placeholder), style = style, color = ElementTheme.colors.textSecondary)
                    }
                    inner()
                },
            )
            IconButton(
                onClick = { eventSink(FeedPostEvent.Send) },
                enabled = field.canSend,
                modifier = Modifier.testTag(TestTags.spiralFeedCommentSend),
            ) {
                Icon(
                    imageVector = CompoundIcons.Send(),
                    contentDescription = stringResource(SpiralStrings.a11y_feed_send_comment),
                    tint = if (field.canSend) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconDisabled,
                )
            }
        }
        field.counter?.let { counter ->
            Text(
                text = when (counter) {
                    is FeedTextCounter.Left -> pluralStringResource(SpiralPlurals.screen_feed_composer_characters_left, counter.count, counter.count)
                    is FeedTextCounter.Over -> pluralStringResource(SpiralPlurals.screen_feed_composer_characters_over, counter.count, counter.count)
                },
                style = ElementTheme.typography.fontBodySmMedium,
                color = if (counter is FeedTextCounter.Over) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
            )
        }
    }
}

/** Deleting shows at once; a switch or an unhide only once it takes a moment, so a quick answer doesn't flash it. */
@Composable
private fun Progress(progress: FeedPostProgress?) {
    when (progress) {
        FeedPostProgress.Deleting -> ProgressDialog(text = stringResource(SpiralStrings.screen_feed_post_deleting))
        FeedPostProgress.Working -> {
            var isShown by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(WORK_PROGRESS_DELAY)
                isShown = true
            }
            if (isShown) ProgressDialog()
        }
        null -> Unit
    }
}

private val WORK_PROGRESS_DELAY = 200.milliseconds

@Composable
private fun Dialog(dialog: FeedPostDialog?, eventSink: (FeedPostEvent) -> Unit) {
    when (dialog) {
        FeedPostDialog.ConfirmDeletePost -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_feed_post_delete_title),
            content = stringResource(SpiralStrings.screen_feed_post_delete_message),
            submitText = stringResource(SpiralStrings.screen_feed_post_delete),
            destructiveSubmit = true,
            onSubmitClick = { eventSink(FeedPostEvent.ConfirmDeletePost) },
            onDismiss = { eventSink(FeedPostEvent.DismissDialog) },
        )
        is FeedPostDialog.ConfirmDeleteComment -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_feed_comment_delete_title),
            content = stringResource(SpiralStrings.screen_feed_comment_delete_message),
            submitText = stringResource(SpiralStrings.screen_feed_comment_delete),
            destructiveSubmit = true,
            onSubmitClick = { eventSink(FeedPostEvent.ConfirmDeleteComment(dialog.commentId)) },
            onDismiss = { eventSink(FeedPostEvent.DismissDialog) },
        )
        is FeedPostDialog.ActionFailed -> ErrorDialog(
            title = stringResource(dialog.title),
            content = stringResource(dialog.message),
            onSubmit = { eventSink(FeedPostEvent.DismissDialog) },
        )
        is FeedPostDialog.CommentRefused -> ErrorDialog(
            title = stringResource(dialog.refusal.title),
            content = dialog.refusal.message.text(),
            onSubmit = { eventSink(FeedPostEvent.DismissDialog) },
        )
        null -> Unit
    }
}

internal fun io.element.android.libraries.feed.api.model.FeedAuthor.toRef() = FeedAuthorRef(
    name = name,
    avatarUrl = avatarUrl,
    bio = bio,
    isOfficial = isOfficial,
    isNameWithheld = isNameWithheld,
)

private const val KEY_HIDDEN = "hidden"
private const val KEY_BANNER = "banner"
private const val KEY_POST = "post"
private const val KEY_COMMENTS_TITLE = "comments_title"
private const val KEY_COMMENTS_STATE = "comments_state"
private const val KEY_COMMENTS_OFF = "comments_off"
private const val KEY_COMMENT = "comment"
private const val KEY_MORE = "more"
private const val KEY_PENDING = "pending"

@PreviewsDayNight
@Composable
internal fun SpiralFeedPostPageViewPreview(@PreviewParameter(FeedPostPageStatePreviewParam::class) state: FeedPostPageState) = ElementPreview {
    SpiralFeedPostPageView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW)
}
