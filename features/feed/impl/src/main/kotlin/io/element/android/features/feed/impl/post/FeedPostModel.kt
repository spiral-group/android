/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import io.element.android.features.feed.impl.components.FeedActionFailure
import io.element.android.features.feed.impl.components.FeedPostRefusal
import io.element.android.features.feed.impl.components.FeedWords
import io.element.android.features.feed.impl.components.feedCommentRefusal
import io.element.android.features.feed.impl.components.isDailyCap
import io.element.android.features.feed.impl.components.isRetryOnly
import io.element.android.features.feed.impl.composer.FeedRulesSheetState
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedEngagementMessage
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.map
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedStanding
import io.element.android.libraries.feed.api.reconcile.FeedApplied
import io.element.android.libraries.feed.api.reconcile.FeedPageOf
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.api.reconcile.FeedPagerNotice
import io.element.android.libraries.feed.api.reconcile.FeedReconcile
import io.element.android.libraries.feed.api.rules.FeedRules
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/** How the page's own read of the post went. */
sealed interface FeedPostRead {
    data object Reading : FeedPostRead

    data object Read : FeedPostRead

    /** The feed's 404: "not available", no Retry. Final, also over a post that showed. */
    data object NotFound : FeedPostRead

    /** The feed is off: also over a post that showed (W12 § 1, rule 2). */
    data object Unavailable : FeedPostRead

    /** Nothing to show and the read failed: Retry. Over a shown post a failure is only a snackbar. */
    data class Failed(val error: FeedError) : FeedPostRead
}

/**
 * What a post's page keeps while its node lives, also while another page covers it (W12 § 6.3): its read of the post, the comments'
 * pager, the standing, and the page's actions with their progress and dialogs. The post itself and its comments are the store's, so a
 * like or a count shows everywhere at once. [scope] is the node's.
 *
 * An action outlives the page's composition: its request and the store's write run in [sessionScope], as the engagement's do, so a
 * delete that a page pushed over the post doesn't stop still deletes. Its answer closes only this page ([onClose] closes it by identity).
 */
@OptIn(DelicateCoroutinesApi::class)
class FeedPostModel(
    val postId: String,
    private val scope: CoroutineScope,
    private val sessionScope: CoroutineScope,
    private val service: FeedService,
    private val store: FeedStore,
    private val engagement: FeedEngagement,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val deletes: FeedPostDeletes,
    private val drafts: FeedCommentDrafts,
    restored: FeedPostSavedState,
    private val onClose: () -> Unit,
) {
    private val _read = MutableStateFlow<FeedPostRead>(FeedPostRead.Reading)
    val read: StateFlow<FeedPostRead> = _read

    private val _notices = MutableSharedFlow<FeedPagerNotice>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Snackbars of the post's read; the comments' are [comments]' own. */
    val notices: SharedFlow<FeedPagerNotice> = _notices

    private var readJob: Job? = null

    private val _standing = MutableStateFlow<FeedStanding?>(null)

    /** Read once the field shows; `null` until then, or when the read failed. */
    val standing: StateFlow<FeedStanding?> = _standing
    private var standingJob: Job? = null

    private val _progress = MutableStateFlow<FeedPostProgress?>(null)
    val progress: StateFlow<FeedPostProgress?> = _progress

    private val _dialog = MutableStateFlow<FeedPostDialog?>(null)
    val dialog: StateFlow<FeedPostDialog?> = _dialog

    private val _rules = MutableStateFlow<FeedRulesSheetState?>(null)

    /** The rules sheet, for comments refused for them. */
    val rules: StateFlow<FeedRulesSheetState?> = _rules

    /** Every comment refused for the rules since the sheet was last answered: each is sent again, with its own key, once they are agreed. */
    private val refusedForRules = LinkedHashSet<String>()

    /** Agreed to on this page: a later refusal for the rules is a pause on the server's side, not a sheet again. Kept by the node. */
    private var hasAcceptedRules = restored.hasAcceptedRules

    /** Rebuilt while its delete was on its way; settled once, by [settleRestoredDelete]. */
    private var isRestoredDeleting = restored.isDeleting

    /** The comment being written on this post, on whichever of its pages. */
    var draft: FeedCommentDraft
        get() = drafts[postId]
        set(value) {
            drafts[postId] = value
        }

    init {
        drafts.restore(postId, restored.draft)
    }

    /** What the node saves, for the page rebuilt after a recreation or a process death. */
    fun savedState() = FeedPostSavedState(
        // Also when saved again before it settled what it was rebuilt with
        isDeleting = _progress.value == FeedPostProgress.Deleting || isRestoredDeleting,
        hasAcceptedRules = hasAcceptedRules,
        draft = draft,
    )

    /** Oldest first; a re-read goes from the start to the last shown comment (W12 § 5), and the next page waits for a tap. */
    val comments = FeedPager(
        scope = scope,
        load = ::loadComments,
        onFirst = { page, _ ->
            store.setComments(postId, page.items, page.nextCursor)
            FeedApplied(shown = page.items.size, nextCursor = page.nextCursor)
        },
        onMore = { page -> store.appendComments(postId, page.items, page.nextCursor) },
        hasKeptPage = { false },
    )

    /**
     * For a page rebuilt while its delete was on its way, once its node is in the stack (a close before that finds no page): the page
     * that asked went with its node, so this one takes the answer. One the old page took closes it in silence, or shows its refusal. With
     * none at all, as after a process death, the answer is unknown and the post is read again: gone, the page says it was deleted and
     * closes (the old page's snackbar went with the process, if the person ever saw it); there, it shows; a failed read leaves it to
     * the page's own read. Once only.
     */
    fun settleRestoredDelete() {
        if (!isRestoredDeleting) return
        isRestoredDeleting = false
        val answer = deletes.answer(postId)
        if (answer != null) return takeDeleteAnswer(answer)
        // The old page took it and said so, after this state was saved: closed, or the refusal it showed
        when (val settled = deletes.settled(postId)) {
            FeedPostDeletes.Settled.Deleted -> onClose()
            is FeedPostDeletes.Settled.Refused -> settleDelete(settled.error)
            null -> confirmUnknownDelete()
        }
    }

    private fun confirmUnknownDelete() {
        _progress.value = FeedPostProgress.Deleting
        scope.launch {
            val result = try {
                guarded { service.post(postId, asked = false) }
            } finally {
                _progress.value = null
            }
            when {
                result is FeedResult.Success -> {
                    store.upsertPosts(listOf(result.value))
                    _read.value = FeedPostRead.Read
                }
                result is FeedResult.Failure && result.error == FeedError.NotFound -> {
                    store.removePost(postId)
                    snackbar(SpiralStrings.screen_feed_post_deleted)
                    onClose()
                }
                // Anything else is the page's own read to say, with its Retry
                else -> Unit
            }
        }
    }

    /**
     * Reads the post. A post the store holds shows meanwhile (from a list), else the placeholder (a link, a push). A newer read drops
     * an older one's answer.
     */
    fun readPost(asked: Boolean) {
        readJob?.cancel()
        if (_read.value !is FeedPostRead.Read) _read.value = FeedPostRead.Reading
        readJob = scope.launch {
            when (val result = service.post(postId, asked)) {
                is FeedResult.Success -> {
                    store.upsertPosts(listOf(result.value))
                    _read.value = FeedPostRead.Read
                }
                is FeedResult.Failure -> {
                    val isShown = store.post(postId).first() is FeedPostEntry.Held
                    _read.value = when {
                        result.error == FeedError.NotFound -> FeedPostRead.NotFound
                        result.error == FeedError.Unavailable -> FeedPostRead.Unavailable
                        isShown -> {
                            when {
                                result.error !is FeedError.RateLimited -> _notices.tryEmit(FeedPagerNotice.RefreshFailed)
                                asked -> _notices.tryEmit(FeedPagerNotice.SlowDown)
                            }
                            FeedPostRead.Read
                        }
                        else -> FeedPostRead.Failed(result.error)
                    }
                }
            }
        }
    }

    /** Once, when the comment field first shows: the daily cap and the rules. A failure leaves it unknown; the server decides. */
    fun readStanding() {
        if (standingJob != null) return
        standingJob = scope.launch { _standing.value = service.standing().getOrNull() }
    }

    fun dismissDialog() {
        _dialog.value = null
    }

    fun askToDeletePost() {
        _dialog.value = FeedPostDialog.ConfirmDeletePost
    }

    fun askToDeleteComment(commentId: String) {
        _dialog.value = FeedPostDialog.ConfirmDeleteComment(commentId)
    }

    fun like() {
        sessionScope.launch { engagement.toggleLike(postId).message?.let(::snackbar) }
    }

    /** Hide and unhide wait for the server, with blocking progress once they take a moment (W12 § 4). */
    fun setHidden(isHidden: Boolean) = work(if (isHidden) null else FeedActionFailure.Unhide) {
        when (val result = engagement.setHidden(postId, isHidden)) {
            is FeedEngagementResult.Done -> {
                result.message?.let(::snackbar)
                null
            }
            // A hide's refusal is its snackbar; an unhide's is its dialog.
            is FeedEngagementResult.Refused -> if (isHidden) {
                snackbar(result.message)
                null
            } else {
                result.error
            }
            FeedEngagementResult.Ignored -> null
        }
    }

    fun setCommentsEnabled(isEnabled: Boolean) = work(FeedActionFailure.ToggleComments) {
        when (val result = service.setCommentsEnabled(postId, isEnabled)) {
            is FeedResult.Success -> {
                store.upsertPosts(listOf(result.value))
                snackbar(if (isEnabled) SpiralStrings.screen_feed_comments_turned_on else SpiralStrings.screen_feed_comments_turned_off)
                null
            }
            is FeedResult.Failure -> result.error
        }
    }

    /**
     * Deleted, or gone already: out of the store, said so once, and this page closes; the store's write is done whatever the page does.
     * The answer is also the session's ([deletes]), for the page rebuilt from this one's saved state if the activity is recreated.
     */
    fun deletePost() {
        if (_progress.value != null) return
        _dialog.value = null
        _progress.value = FeedPostProgress.Deleting
        val answer = deletes.begin(postId)
        sessionScope.launch(start = CoroutineStart.ATOMIC) {
            val error = try {
                guarded { service.deletePost(postId) }.errorOrNull()
            } finally {
                _progress.value = null
            }
            val isDeleted = error == null || error == FeedError.NotFound
            if (isDeleted) {
                store.removePost(postId)
                snackbar(SpiralStrings.screen_feed_post_deleted)
            }
            answer.complete(if (isDeleted) null else error)
            // This page lives: it settles its answer. Otherwise a page rebuilt from it takes it, and this close finds no page.
            if (scope.isActive) deletes.taken(postId, answer)
            settleDelete(if (isDeleted) null else error)
        }
    }

    private fun takeDeleteAnswer(answer: Deferred<FeedError?>) {
        _progress.value = FeedPostProgress.Deleting
        scope.launch {
            val error = answer.await()
            _progress.value = null
            deletes.taken(postId, answer)
            settleDelete(error)
        }
    }

    private fun settleDelete(error: FeedError?) {
        if (error == null) {
            onClose()
        } else {
            _dialog.value = FeedPostDialog.ActionFailed(FeedActionFailure.DeletePost.title, FeedActionFailure.DeletePost.message(error))
        }
    }

    /** Out with its replies' «Replying to», the post's count −1 (the store's). [onDeleted] lets the page drop a reply to it. */
    fun deleteComment(commentId: String, onDeleted: () -> Unit) {
        _dialog.value = null
        sessionScope.launch(start = CoroutineStart.ATOMIC) {
            val error = guarded { service.deleteComment(commentId) }.errorOrNull()
            if (error == null || error == FeedError.NotFound) {
                store.removeComment(commentId, postId)
                onDeleted()
                snackbar(SpiralStrings.screen_feed_comment_deleted)
            } else {
                _dialog.value = FeedPostDialog.ActionFailed(FeedActionFailure.DeleteComment.title, FeedActionFailure.DeleteComment.message(error))
            }
        }
    }

    /** Sent once by its key, through the store, in the session; what the answer says is the page's. */
    fun sendComment(text: String, replyTo: FeedComment?, key: String) {
        sessionScope.launch { onCommentAnswer(key, store.sendComment(postId, text, replyTo, key)) }
    }

    fun retryComment(key: String) {
        sessionScope.launch { onCommentAnswer(key, store.retryComment(key)) }
    }

    fun discardComment(key: String) {
        synchronized(refusedForRules) { refusedForRules -= key }
        store.discardComment(key)
    }

    fun acceptRules() {
        if (_rules.value?.isAccepting == true) return
        _rules.value = FeedRulesSheetState(isAccepting = true, hasFailed = false)
        sessionScope.launch(start = CoroutineStart.ATOMIC) {
            when (val result = guarded { service.acceptRules(FeedRules.VERSION) }) {
                is FeedResult.Success -> {
                    hasAcceptedRules = true
                    _standing.value = result.value
                    _rules.value = null
                    // Each comment refused for them, with its own key, once more.
                    takeRefusedForRules().forEach { key -> onCommentAnswer(key, store.retryComment(key)) }
                }
                is FeedResult.Failure -> if (result.error is FeedError.RulesNotAccepted) {
                    _rules.value = null
                    takeRefusedForRules()
                    // Only an update brings newer rules; older or unnamed ones are a pause on the server's side.
                    val isOutdated = FeedRules.isOutdated((result.error as FeedError.RulesNotAccepted).currentVersion)
                    _dialog.value = FeedPostDialog.CommentRefused(if (isOutdated) UPDATE_REQUIRED else RULES_PAUSED)
                } else {
                    _rules.value = FeedRulesSheetState(isAccepting = false, hasFailed = true)
                }
            }
        }
    }

    fun declineRules() {
        if (_rules.value?.isAccepting == true) return
        _rules.value = null
        takeRefusedForRules()
    }

    private fun takeRefusedForRules(): List<String> = synchronized(refusedForRules) { refusedForRules.toList().also { refusedForRules.clear() } }

    /** W12 § 6.5. */
    private fun onCommentAnswer(key: String, result: FeedResult<FeedComment>?) {
        val error = (result as? FeedResult.Failure)?.error ?: return
        when {
            error is FeedError.RulesNotAccepted -> when {
                FeedRules.isOutdated(error.currentVersion) -> _dialog.value = FeedPostDialog.CommentRefused(UPDATE_REQUIRED)
                hasAcceptedRules -> _dialog.value = FeedPostDialog.CommentRefused(feedCommentRefusal(FeedError.ReadOnly, dailyCap = null))
                else -> {
                    synchronized(refusedForRules) { refusedForRules += key }
                    if (_rules.value == null) _rules.value = FeedRulesSheetState(isAccepting = false, hasFailed = false)
                }
            }
            // Nothing answered, or the server will take it shortly: the row's Retry is enough.
            error.isRetryOnly() -> Unit
            else -> {
                if (error == FeedError.NotFound) readPost(asked = false)
                if (error.isDailyCap()) rereadStanding()
                _dialog.value = FeedPostDialog.CommentRefused(feedCommentRefusal(error, dailyCap = _standing.value?.commentsPerDay))
            }
        }
    }

    private fun rereadStanding() {
        scope.launch { service.standing().getOrNull()?.let { _standing.value = it } }
    }

    /** A switch, a hide or an unhide: one at a time; the view shows the progress after 200 ms; a failure is a dialog of its family. */
    private fun work(failure: FeedActionFailure?, block: suspend () -> FeedError?) {
        if (_progress.value != null) return
        _progress.value = FeedPostProgress.Working
        sessionScope.launch(start = CoroutineStart.ATOMIC) {
            val error = try {
                block()
            } finally {
                _progress.value = null
            }
            if (error != null && failure != null) _dialog.value = FeedPostDialog.ActionFailed(failure.title, failure.message(error))
        }
    }

    private fun snackbar(words: Int) = snackbarDispatcher.post(SnackbarMessage(words))

    private fun snackbar(message: FeedEngagementMessage) = snackbar(message.words)

    private suspend fun loadComments(cursor: String?, asked: Boolean): FeedResult<FeedPageOf<FeedComment>> = if (cursor == null) {
        val lastShown = store.comments(postId).first()?.comments?.lastOrNull()?.id
        FeedReconcile.rereadUntil(
            lastShownId = lastShown,
            read = { from -> service.comments(postId, from, asked).map { FeedReconcile.Page(it.items, it.nextCursor) } },
            id = { it.id },
        ).map { FeedPageOf(it.items, it.nextCursor) }
    } else {
        service.comments(postId, cursor, asked).map { FeedPageOf(it.items, it.nextCursor) }
    }
}

private val FeedEngagementResult.message: FeedEngagementMessage?
    get() = when (this) {
        is FeedEngagementResult.Done -> message
        is FeedEngagementResult.Refused -> message
        FeedEngagementResult.Ignored -> null
    }

/** A call that throws is a failure of its own, never of the session; a cancellation goes on. */
private suspend fun <T> guarded(call: suspend () -> FeedResult<T>): FeedResult<T> = try {
    call()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Timber.tag("Feed").e("A feed call broke: ${e.javaClass.simpleName}")
    FeedResult.Failure(FeedError.Transport)
}

/** The server's rules are newer than this build's (W12 § 6.5). */
internal val UPDATE_REQUIRED = FeedPostRefusal(
    SpiralStrings.screen_feed_composer_update_required_title,
    FeedWords.Plain(SpiralStrings.screen_feed_comment_update_required_message),
)

/** The server's rules are older or unnamed, as mid-deploy: an update would change nothing. */
internal val RULES_PAUSED = FeedPostRefusal(
    SpiralStrings.screen_feed_composer_error_read_only_title,
    FeedWords.Plain(SpiralStrings.screen_feed_composer_rules_paused_message),
)
