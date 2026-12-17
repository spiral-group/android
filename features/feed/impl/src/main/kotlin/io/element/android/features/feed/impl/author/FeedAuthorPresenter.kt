/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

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
import io.element.android.features.feed.api.FeedAuthorRef
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.rememberStoreState
import io.element.android.features.feed.impl.post.words
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/**
 * An author's page (W12 § 6.6): who they are, as the card that opened it showed them (nothing reads a profile), then their posts; or
 * the person's own posts in every state, with no actions. Message opens a chat that exists or is waiting for them, else asks first;
 * Block puts them on the account's ignore list and closes the page.
 */
class FeedAuthorPresenter(
    private val model: FeedAuthorModel,
    private val author: FeedAuthorRef?,
    private val store: FeedStore,
    private val engagement: FeedEngagement,
    private val matrixClient: MatrixClient,
    private val startDMAction: StartDMAction,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val pages: FeedPages,
    private val onOpenRoom: (RoomId) -> Unit,
    private val onClose: () -> Unit,
) : Presenter<FeedAuthorState> {
    @Composable
    override fun present(): FeedAuthorState {
        val pager by model.pager.state.collectAsState()
        val list by rememberStoreState(model.list, null) { store.list(model.list) }
        val ignored by matrixClient.ignoredUsersFlow.collectAsState()
        val ownUser by matrixClient.userProfile.collectAsState()
        val line by store.syncLine.collectAsState()
        var revealed by remember { mutableStateOf(persistentSetOf<String>()) }
        var isOpeningChat by remember { mutableStateOf(false) }
        var isBlocking by remember { mutableStateOf(false) }
        var dialog by remember { mutableStateOf<FeedAuthorDialog?>(null) }
        val coroutineScope = rememberCoroutineScope()

        LifecycleStartEffect(model) {
            val shown = store.show(model.list) { model.pager.reread() }
            // A first page that didn't load is read again when the page shows again; a shown one isn't.
            model.pager.onShown()
            onStopOrDispose { shown.close() }
        }
        LaunchedEffect(model) {
            model.pager.notices.collect { snackbarDispatcher.post(SnackbarMessage(it.words)) }
        }

        val isOwn = model.userId == null
        val userId = model.userId ?: ownUser.userId.value
        val posts = list?.posts.orEmpty()
        val header = headerOf(userId = userId, isOwn = isOwn, author = author, ownUser = ownUser, posts = posts)
        val isBlocked = !isOwn && ignored.any { it.value == userId }
        // Spiral's account is never blocked, nor anyone before the page knows whether it is them; nor a person the person blocks messaged.
        val canBlock = !isOwn && header != null && !header.isOfficial
        val canMessage = !isOwn && header != null && !header.isNameWithheld && !header.isOfficial && !isBlocked
        // Read by the handlers at the time of the event: they outlive the composition that made them, and re-check what they offer.
        val currentHeader by rememberUpdatedState(header)
        val mayBlock by rememberUpdatedState(canBlock)
        val mayMessage by rememberUpdatedState(canMessage)

        suspend fun startChat(create: Boolean) {
            when (val outcome = chatWith(userId, currentHeader, create)) {
                is ChatOutcome.Open -> onOpenRoom(outcome.roomId)
                ChatOutcome.Ask -> dialog = FeedAuthorDialog.ConfirmStartChat
                ChatOutcome.Failed -> dialog = FeedAuthorDialog.ChatFailed
            }
        }

        fun handleEvent(event: FeedAuthorEvent) {
            when (event) {
                FeedAuthorEvent.Retry -> model.pager.retryFirst()
                is FeedAuthorEvent.LoadMore -> model.pager.loadMore(event.asked)
                is FeedAuthorEvent.Card -> when (event.action) {
                    FeedCardAction.Reveal -> revealed = revealed.adding(event.postId)
                    FeedCardAction.Like -> coroutineScope.launch {
                        engagement.toggleLike(
                        event.postId
                    ).message()?.let { snackbarDispatcher.post(SnackbarMessage(it)) }
                    }
                    FeedCardAction.Hide -> coroutineScope.launch {
                        engagement.setHidden(event.postId, isHidden = true).message()?.let { snackbarDispatcher.post(SnackbarMessage(it)) }
                    }
                    else -> Unit
                }
                FeedAuthorEvent.Message -> if (mayMessage && !isOpeningChat) {
                    isOpeningChat = true
                    coroutineScope.launch {
                        try {
                            startChat(create = false)
                        } finally {
                            isOpeningChat = false
                        }
                    }
                }
                FeedAuthorEvent.ConfirmStartChat -> if (mayMessage) {
                    dialog = null
                    isOpeningChat = true
                    coroutineScope.launch {
                        try {
                            startChat(create = true)
                        } finally {
                            isOpeningChat = false
                        }
                    }
                }
                FeedAuthorEvent.Block -> if (mayBlock) dialog = FeedAuthorDialog.ConfirmBlock
                FeedAuthorEvent.ConfirmBlock -> if (mayBlock) {
                    dialog = null
                    isBlocking = true
                    coroutineScope.launch {
                        val result = matrixClient.ignoreUser(UserId(userId))
                        isBlocking = false
                        if (result.isSuccess) onClose() else dialog = FeedAuthorDialog.BlockFailed
                    }
                }
                FeedAuthorEvent.Unblock -> dialog = FeedAuthorDialog.ConfirmUnblock
                FeedAuthorEvent.ConfirmUnblock -> {
                    dialog = null
                    isBlocking = true
                    coroutineScope.launch {
                        val result = matrixClient.unignoreUser(UserId(userId))
                        isBlocking = false
                        if (result.isFailure) dialog = FeedAuthorDialog.UnblockFailed
                    }
                }
                FeedAuthorEvent.DismissDialog -> dialog = null
            }
        }

        val handler by rememberUpdatedState<(FeedAuthorEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedAuthorEvent -> handler(event) } }

        val content = contentOf(pager.first, hasList = list != null, isEmpty = posts.isEmpty() && pager.more == FeedMoreRow.Exhausted)
        val more = if (pager.first == FeedFirstPage.Shown) pager.more else FeedMoreRow.Exhausted
        return FeedAuthorState(
            header = header,
            isOwn = isOwn,
            content = content,
            // A blocked person's posts leave at once.
            posts = (if (isBlocked) emptyList() else posts).toImmutableList(),
            // The bottom row follows the pager: none until its first page is shown
            more = if (content is FeedAuthorContent.Posts && !isBlocked) more else FeedMoreRow.Exhausted,
            canMessage = canMessage,
            canBlock = canBlock,
            isBlocked = isBlocked,
            isOpeningChat = isOpeningChat,
            isBlocking = isBlocking,
            dialog = dialog,
            revealed = revealed,
            // The page is the author's already.
            pages = pages.copy(author = false),
            line = line,
            eventSink = eventSink,
        )
    }

    /** The chat there is; else a direct invite from them; else, when [create], a new one, or the person is asked first. */
    private suspend fun chatWith(userId: String, header: FeedAuthorHeader?, create: Boolean): ChatOutcome {
        val user = MatrixUser(UserId(userId), displayName = header?.name, avatarUrl = header?.avatarUrl)
        val action = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        startDMAction.execute(user, createIfDmDoesNotExist = create, actionState = action)
        return when (val result = action.value) {
            is AsyncAction.Success -> ChatOutcome.Open(result.data)
            // No chat yet: one waiting for the person is theirs; else they are asked before one is made.
            is ConfirmingStartDmWithMatrixUser -> pendingInviteFrom(UserId(userId))?.let(ChatOutcome::Open) ?: ChatOutcome.Ask
            else -> ChatOutcome.Failed
        }
    }

    private sealed interface ChatOutcome {
        data class Open(val roomId: RoomId) : ChatOutcome

        data object Ask : ChatOutcome

        data object Failed : ChatOutcome
    }

    /** A direct invite from them the person hasn't answered: their chat, which the SDK's look-up doesn't see (W12 § 10.5). */
    private fun pendingInviteFrom(userId: UserId): RoomId? = matrixClient.roomListService.allRooms.summaries.replayCache.lastOrNull().orEmpty()
        .firstOrNull { it.info.currentUserMembership == CurrentUserMembership.INVITED && it.info.isDirect && it.info.inviter?.userId == userId }
        ?.roomId
}

/** The person's own from their profile; someone else's as the card showed them, else as their posts say. */
private fun headerOf(userId: String, isOwn: Boolean, author: FeedAuthorRef?, ownUser: MatrixUser, posts: List<FeedPost>): FeedAuthorHeader? {
    val fromPosts = posts.firstOrNull()?.author
    return when {
        isOwn -> FeedAuthorHeader(
            userId = userId,
            name = ownUser.displayName,
            avatarUrl = ownUser.avatarUrl,
            bio = fromPosts?.bio,
            isOfficial = fromPosts?.isOfficial == true,
            isNameWithheld = false,
        )
        author != null -> FeedAuthorHeader(userId, author.name, author.avatarUrl, author.bio, author.isOfficial, author.isNameWithheld)
        fromPosts != null -> FeedAuthorHeader(userId, fromPosts.name, fromPosts.avatarUrl, fromPosts.bio, fromPosts.isOfficial, fromPosts.isNameWithheld)
        else -> null
    }
}

/**
 * The posts follow their pager (W12 § 1): a first page that failed is its error with Retry, also when the store holds a list from
 * before; while it is on its way a list the store holds shows. Empty only after a read that reached the end, and once the store's list
 * is here: before it, the placeholders (no jumps).
 */
internal fun contentOf(first: FeedFirstPage, hasList: Boolean, isEmpty: Boolean): FeedAuthorContent = when {
    first == FeedFirstPage.Unavailable -> FeedAuthorContent.Unavailable
    first is FeedFirstPage.Failed -> if (first.error == FeedError.NotFound) FeedAuthorContent.NotAvailable else FeedAuthorContent.Failed
    !hasList -> FeedAuthorContent.Loading
    first == FeedFirstPage.Shown -> FeedAuthorContent.Posts(isEmpty = isEmpty)
    else -> FeedAuthorContent.Posts(isEmpty = false)
}

private fun FeedEngagementResult.message(): Int? = when (this) {
    is FeedEngagementResult.Done -> message?.words
    is FeedEngagementResult.Refused -> message.words
    FeedEngagementResult.Ignored -> null
}
