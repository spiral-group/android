/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.isAvailable
import io.element.android.features.feed.impl.components.rememberStoreState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.feed.api.FeedEngagementMessage
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.model.FeedStanding
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.reconcile.FeedPagerNotice
import io.element.android.libraries.feed.api.rules.FeedNoticeContent
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedText
import io.element.android.libraries.spiralrules.feed.FeedTextKind
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import java.util.UUID

/**
 * A post on its own page (W12 § 6.3, § 6.5; A19-A21 § 7.4). The post and its comments are the store's; how far they were read is
 * [model]'s, which outlives the page's composition while another page covers it. Opened from a list the post shows at once and is read
 * again; from a link it is read first. A failed read shows its error with Retry, never an empty page.
 *
 * Comments are sent once by their key through the store, in the session: leaving the page stops none. The field's text is
 * the post's draft ([FeedCommentDrafts]), which outlives the page.
 */
class FeedPostPagePresenter(
    private val model: FeedPostModel,
    private val store: FeedStore,
    private val service: FeedService,
    private val matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val pages: FeedPages,
    /** The comment to scroll to once, the one an activity row is about. */
    private val focusedCommentId: String? = null,
) : Presenter<FeedPostPageState> {
    private val postId = model.postId

    @Composable
    override fun present(): FeedPostPageState {
        val entry by rememberStoreState(postId, FeedPostEntry.NotHeld) { store.post(postId) }
        val read by model.read.collectAsState()
        val pager by model.comments.state.collectAsState()
        val commentList by rememberStoreState(postId, null) { store.comments(postId) }
        val pendingComments by remember { store.pendingComments(postId) }.collectAsState(initial = persistentListOf())
        val standing by model.standing.collectAsState()
        val ignored by matrixClient.ignoredUsersFlow.collectAsState()
        val line by store.syncLine.collectAsState()
        var revealed by remember { mutableStateOf(persistentSetOf<String>()) }
        val draft = model.draft
        // Scrolled to once: a later read of the comments doesn't move the person's place
        var focused by rememberSaveable { mutableStateOf(focusedCommentId) }
        val progress by model.progress.collectAsState()
        val dialog by model.dialog.collectAsState()
        val rules by model.rules.collectAsState()
        var statementAttempt by remember { mutableIntStateOf(0) }
        var statement by remember { mutableStateOf<FeedStatement>(FeedStatement.Loading) }

        LifecycleStartEffect(model) {
            val shown = store.showPost(postId)
            onStopOrDispose { shown.close() }
        }
        LaunchedEffect(model) {
            if (model.read.value !is FeedPostRead.Read) model.readPost(asked = false)
        }
        LaunchedEffect(model) {
            model.notices.collect { snackbarDispatcher.post(SnackbarMessage(it.words)) }
        }
        LaunchedEffect(model) {
            model.comments.notices.collect { snackbarDispatcher.post(SnackbarMessage(it.words)) }
        }

        val blocked = remember(ignored) { ignored.mapTo(HashSet()) { it.value } }
        val post = (entry as? FeedPostEntry.Held)?.post
        val content = contentOf(entry = entry, read = read, blocked = blocked)
        val shownPost = (content as? FeedPostContent.Shown)?.post
        val isVisible = shownPost?.state == FeedPostState.Visible
        val readsComments = isVisible && (shownPost.commentsEnabled || shownPost.isAuthor)
        val hasField = isVisible && shownPost.commentsEnabled
        // Read by the handlers at the time of the event: they outlive the composition that made them.
        val canComment by rememberUpdatedState(hasField)

        // The comments are read only where they show; and shown to the store, which reads them again when they go stale.
        LifecycleStartEffect(readsComments) {
            val shown = if (readsComments) {
                model.comments.onShown()
                store.show(FeedListId.Comments(postId)) { model.comments.reread() }
            } else {
                null
            }
            onStopOrDispose { shown?.close() }
        }
        LaunchedEffect(hasField) {
            if (hasField) model.readStanding()
        }

        // The statement of the banner's kind; read again when the kind changes, and an answer for the old kind is dropped with its effect.
        val bannerKind = shownPost?.takeIf { it.isAuthor }?.bannerKind()
        LaunchedEffect(bannerKind, statementAttempt) {
            statement = FeedStatement.Loading
            val kind = bannerKind ?: return@LaunchedEffect
            statement = readStatement(kind)
        }

        fun send() {
            val sent = model.draft
            if (!canComment || !FeedTextKind.Comment.isPostable(FeedText.length(sent.text))) return
            val replyTo = commentList?.comments?.firstOrNull { it.id == sent.replyToId }
            // The field clears at once: a second tap has nothing to send.
            model.draft = FeedCommentDraft()
            model.sendComment(sent.text, replyTo, key = UUID.randomUUID().toString())
        }

        fun handleEvent(event: FeedPostEvent) {
            when (event) {
                FeedPostEvent.Retry -> model.readPost(asked = true)
                is FeedPostEvent.Card -> when (event.action) {
                    FeedCardAction.Reveal -> revealed = revealed.adding(postId)
                    FeedCardAction.Like -> model.like()
                    FeedCardAction.Hide -> model.setHidden(isHidden = true)
                    else -> Unit
                }
                is FeedPostEvent.Menu -> when (event.item) {
                    FeedPostMenuItem.TurnCommentsOff -> model.setCommentsEnabled(isEnabled = false)
                    FeedPostMenuItem.TurnCommentsOn -> model.setCommentsEnabled(isEnabled = true)
                    // Not optimistic: the box says so once the server said yes.
                    FeedPostMenuItem.Hide -> model.setHidden(isHidden = true)
                    // The view opens the report's page
                    FeedPostMenuItem.Report -> Unit
                    FeedPostMenuItem.Delete -> model.askToDeletePost()
                }
                FeedPostEvent.Unhide -> model.setHidden(isHidden = false)
                FeedPostEvent.RetryStatement -> statementAttempt++
                FeedPostEvent.DeletePost -> model.askToDeletePost()
                FeedPostEvent.ConfirmDeletePost -> model.deletePost()
                FeedPostEvent.DismissDialog -> model.dismissDialog()
                FeedPostEvent.LoadMoreComments -> model.comments.loadMore(asked = true)
                FeedPostEvent.RetryComments -> model.comments.retryFirst()
                is FeedPostEvent.TextChanged -> model.draft = model.draft.copy(text = event.text)
                FeedPostEvent.Send -> send()
                is FeedPostEvent.ReplyTo -> model.draft = model.draft.copy(replyToId = event.commentId)
                FeedPostEvent.CancelReply -> model.draft = model.draft.copy(replyToId = null)
                FeedPostEvent.FocusedCommentShown -> focused = null
                is FeedPostEvent.RevealComment -> revealed = revealed.adding(event.commentId)
                is FeedPostEvent.DeleteComment -> model.askToDeleteComment(event.commentId)
                is FeedPostEvent.ConfirmDeleteComment -> model.deleteComment(event.commentId) {
                    // A reply to it has nothing to answer any more.
                    if (model.draft.replyToId == event.commentId) model.draft = model.draft.copy(replyToId = null)
                }
                is FeedPostEvent.RetryComment -> model.retryComment(event.key)
                is FeedPostEvent.DiscardComment -> model.discardComment(event.key)
                FeedPostEvent.AgreeToRules -> model.acceptRules()
                FeedPostEvent.DeclineRules -> model.declineRules()
            }
        }

        val handler by rememberUpdatedState<(FeedPostEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedPostEvent -> handler(event) } }

        val comments = when {
            !isVisible -> null
            !readsComments -> FeedCommentsContent.Off
            else -> commentsOf(pager.first, list = commentList?.comments, more = pager.more, isOffForAuthor = !shownPost.commentsEnabled)
        }
        val shownComments = if (comments is FeedCommentsContent.Shown) commentList?.comments.orEmpty() else emptyList()
        // The focused comment isn't on the first page (W12 § 12.4): the post stays at its top, and nothing jumps to it later, after a
        // next page or a re-read
        val isFocusAbsent = focused != null && comments is FeedCommentsContent.Shown && shownComments.none { it.id == focused }
        LaunchedEffect(isFocusAbsent) { if (isFocusAbsent) focused = null }
        val replyTo = shownComments.firstOrNull { it.id == draft.replyToId }?.takeIf { hasField }
        val length = FeedText.length(draft.text)
        return FeedPostPageState(
            content = content,
            banner = bannerKind?.let { FeedPostBanner(it, statement) },
            menu = shownPost?.let { menuOf(it, canReport = pages.report) } ?: persistentListOf(),
            comments = comments,
            commentItems = remember(shownComments, pendingComments, hasField, blocked) {
                commentItems(shownComments.filterNot { it.author.userId in blocked }, hasField) +
                    pendingComments.map { FeedCommentItem.Pending(it) }
            }.toImmutableList(),
            more = if (comments is FeedCommentsContent.Shown) bottomRowOf(pager.first, pager.more) else FeedMoreRow.Exhausted,
            field = if (hasField) {
                FeedCommentField(
                    text = draft.text,
                    replyTo = replyTo,
                    counter = FeedTextKind.Comment.counter(length),
                    canSend = FeedTextKind.Comment.isPostable(length),
                    dailyCap = standing?.reachedCommentCap(),
                )
            } else {
                null
            },
            revealed = revealed,
            focusedCommentId = focused,
            progress = progress,
            dialog = dialog.takeIf { rules == null },
            rules = rules,
            pages = pages,
            line = line,
            eventSink = eventSink,
        )
    }

    private suspend fun readStatement(kind: FeedPostBanner.Kind): FeedStatement {
        val wanted = when (kind) {
            FeedPostBanner.Kind.Held -> FeedNoticeKind.Held
            FeedPostBanner.Kind.Removed -> FeedNoticeKind.Removed
            FeedPostBanner.Kind.Sensitive -> FeedNoticeKind.Sensitive
        }
        return when (val result = service.notices(cursor = null, limit = STATEMENT_NOTICES, asked = false)) {
            is FeedResult.Success -> FeedStatement.Found(
                result.value.items
                    .filter { it.postId == postId && it.commentId == null && it.kind == wanted }
                    .maxByOrNull { it.createdAt }
                    ?.let(FeedNoticeContent::of)
            )
            is FeedResult.Failure -> FeedStatement.Failed
        }
    }

    private companion object {
        /** W12 § 6.3: the statement is looked for among the latest 50 notices. */
        const val STATEMENT_NOTICES = 50
    }
}

/** The day's comment cap, once the standing says it is used up; `null` while it isn't, or isn't known. */
private fun FeedStanding.reachedCommentCap(): Int? {
    val cap = commentsPerDay ?: return null
    val today = commentsToday ?: return null
    return cap.takeIf { today >= it }
}

/** The page's content: the store's post over the page's own read. A blocked author's post is "not available" (W12 § 6.3). */
internal fun contentOf(entry: FeedPostEntry, read: FeedPostRead, blocked: Set<String>): FeedPostContent {
    val post = (entry as? FeedPostEntry.Held)?.post
    return when {
        entry == FeedPostEntry.Gone || read == FeedPostRead.NotFound -> FeedPostContent.NotAvailable
        read == FeedPostRead.Unavailable -> FeedPostContent.Unavailable
        post != null -> if (post.isAvailable && post.author.userId !in blocked) FeedPostContent.Shown(post) else FeedPostContent.NotAvailable
        read is FeedPostRead.Failed -> FeedPostContent.Failed
        else -> FeedPostContent.Loading
    }
}

/**
 * The comments follow their pager (W12 § 1): a first page that failed is its error with Retry, also when the store holds a list from
 * before; while it is on its way a list the store holds shows. Empty only after a read that reached the end.
 */
internal fun commentsOf(first: FeedFirstPage, list: List<FeedComment>?, more: FeedMoreRow, isOffForAuthor: Boolean): FeedCommentsContent = when {
    first is FeedFirstPage.Failed -> if (first.error == FeedError.NotFound) FeedCommentsContent.NotAvailable else FeedCommentsContent.Failed
    first == FeedFirstPage.Unavailable || first == FeedFirstPage.Offline -> FeedCommentsContent.Failed
    list != null -> FeedCommentsContent.Shown(isOffForAuthor = isOffForAuthor, isEmpty =
        first == FeedFirstPage.Shown && list.isEmpty() && more == FeedMoreRow.Exhausted)
    else -> FeedCommentsContent.Loading
}

/** The bottom row follows the pager: none until its first page is shown, so it never shows «Load more» and then vanishes. */
internal fun bottomRowOf(first: FeedFirstPage, more: FeedMoreRow): FeedMoreRow = if (first == FeedFirstPage.Shown) more else FeedMoreRow.Exhausted

/** The author's banner: held, removed, or visible and marked sensitive. */
private fun FeedPost.bannerKind(): FeedPostBanner.Kind? = when {
    state == FeedPostState.Held -> FeedPostBanner.Kind.Held
    state == FeedPostState.Removed -> FeedPostBanner.Kind.Removed
    state == FeedPostState.Visible && content.isSensitive -> FeedPostBanner.Kind.Sensitive
    else -> null
}

/** W12 § 6.3: the switch for the author of a visible post; Hide and Report for others'; Delete for the author in any state. */
private fun menuOf(post: FeedPost, canReport: Boolean): ImmutableList<FeedPostMenuItem> = buildList {
    val isVisible = post.state == FeedPostState.Visible
    if (post.isAuthor && isVisible) add(if (post.commentsEnabled) FeedPostMenuItem.TurnCommentsOff else FeedPostMenuItem.TurnCommentsOn)
    if (!post.isAuthor && isVisible && !post.isHidden) add(FeedPostMenuItem.Hide)
    // Only where its page is built
    if (!post.isAuthor && isVisible && canReport) add(FeedPostMenuItem.Report)
    if (post.isAuthor) add(FeedPostMenuItem.Delete)
}.toImmutableList()

/** A reply right under what it answers is set in, without "Replying to"; elsewhere it names whom it answers. */
internal fun commentItems(comments: List<FeedComment>, hasField: Boolean): List<FeedCommentItem> = comments.mapIndexed { index, comment ->
    val reply = comment.replyTo
    val isUnderIt = reply != null && index > 0 && comments[index - 1].id == reply.id
    FeedCommentItem.Comment(
        comment = comment,
        isNested = isUnderIt,
        replyingTo = reply?.author?.takeUnless { isUnderIt },
        canReply = hasField && comment.state == FeedCommentState.Visible,
    )
}

internal val FeedPagerNotice.words: Int
    get() = when (this) {
        FeedPagerNotice.SlowDown -> SpiralStrings.screen_feed_slow_down
        FeedPagerNotice.RefreshFailed -> SpiralStrings.screen_feed_refresh_failed
    }

internal val FeedEngagementMessage.words: Int
    get() = when (this) {
        FeedEngagementMessage.LikeRateLimited -> SpiralStrings.screen_feed_like_rate_limited
        FeedEngagementMessage.PostNotAvailable -> SpiralStrings.screen_feed_post_not_available_title
        FeedEngagementMessage.LikeFailed -> SpiralStrings.screen_feed_like_failed
        FeedEngagementMessage.UnlikeFailed -> SpiralStrings.screen_feed_unlike_failed
        FeedEngagementMessage.Hidden -> SpiralStrings.screen_feed_hidden
        FeedEngagementMessage.HideFailed -> SpiralStrings.screen_feed_hide_failed
    }
