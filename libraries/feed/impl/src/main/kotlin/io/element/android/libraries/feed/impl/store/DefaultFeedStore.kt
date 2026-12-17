/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.store

import io.element.android.libraries.agentplatform.api.newIdempotencyKey
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.coroutine.childScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.feed.api.FeedCommentList
import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedList
import io.element.android.libraries.feed.api.FeedPageSize
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedReread
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.PendingComment
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.code
import io.element.android.libraries.feed.api.core.FeedBadge
import io.element.android.libraries.feed.api.core.FeedCoreFactory
import io.element.android.libraries.feed.api.core.FeedCoreView
import io.element.android.libraries.feed.api.core.FeedCreateCommentAnswer
import io.element.android.libraries.feed.api.core.FeedCreatePostAnswer
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedEffect
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedListAnswer
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedListValues
import io.element.android.libraries.feed.api.core.FeedPostAnswer
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedTicket
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.platformsync.api.SessionStartHook
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The feed of the session over [FeedCoreFactory]'s core (A19-A21 § 3.3): the core holds what merges, this holds the content (text,
 * author, media) that the core's values name, written before them, and performs what the core asks for.
 *
 * Sends run in the session, so leaving a screen cancels none: a caller awaits the answer kept under its key. Everything belongs to one
 * [Life], which ends with the session's screens; what its requests answer afterwards finds another one, or none.
 *
 * One per Matrix client (`FeedStores`): a session graph made anew with a recreated activity shows what is held, and the stream goes on
 * keeping it, instead of reading it all again.
 */
class DefaultFeedStore(
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val service: FeedService,
    private val drafts: FeedDraftStore,
    private val coreFactory: FeedCoreFactory,
) : FeedStore, SessionStartHook {
    private val lock = Any()
    private var life: Life? = null
    private var isEnded = false
    private var lastOwner = 0L

    private val listFlows = HashMap<FeedListId, MutableStateFlow<FeedList?>>()
    private val postFlows = HashMap<String, MutableStateFlow<FeedPostEntry>>()
    private val commentFlows = HashMap<String, MutableStateFlow<FeedCommentList?>>()
    private val pendingCommentFlows = HashMap<String, MutableStateFlow<ImmutableList<PendingComment>>>()

    private val _pendingPosts = MutableStateFlow<ImmutableList<PendingPost>>(persistentListOf())
    override val pendingPosts: StateFlow<ImmutableList<PendingPost>> = _pendingPosts

    private val _sentPostKeys = MutableStateFlow<ImmutableMap<String, String>>(persistentMapOf())
    override val sentPostKeys: StateFlow<ImmutableMap<String, String>> = _sentPostKeys

    private val _newPostCount = MutableStateFlow(0)
    override val newPostCount: StateFlow<Int> = _newPostCount

    private val _activityUnread = MutableStateFlow<Int?>(null)
    override val activityUnread: StateFlow<Int?> = _activityUnread

    private val _noticesUnread = MutableStateFlow<Int?>(null)
    override val noticesUnread: StateFlow<Int?> = _noticesUnread

    override val badge: Flow<Int?> = combine(_activityUnread, _noticesUnread) { activity, notices ->
        if (activity == null && notices == null) null else (activity ?: 0) + (notices ?: 0)
    }

    private val _syncLine = MutableStateFlow<SyncLine?>(null)
    override val syncLine: StateFlow<SyncLine?> = _syncLine

    init {
        sessionCoroutineScope.coroutineContext.job.invokeOnCompletion { onSessionEnded() }
    }

    override fun onSessionStarted() = synchronized(lock) { isEnded = false }

    override fun onSessionEnded() {
        val ended = synchronized(lock) {
            isEnded = true
            val current = life
            life = null
            publish()
            current
        }
        ended?.end()
    }

    override fun list(id: FeedListId): Flow<FeedList?> = synchronized(lock) { listFlows.getOrPut(id) { followedWhileCollected(currentList(id)) } }

    override fun post(id: String): Flow<FeedPostEntry> = synchronized(lock) { postFlows.getOrPut(id) { followedWhileCollected(currentPost(id)) } }

    override fun comments(postId: String): Flow<FeedCommentList?> =
        synchronized(lock) { commentFlows.getOrPut(postId) { followedWhileCollected(currentComments(postId)) } }

    override fun pendingComments(postId: String): Flow<ImmutableList<PendingComment>> =
        synchronized(lock) { pendingCommentFlows.getOrPut(postId) { MutableStateFlow(currentPendingComments(postId)) } }

    override fun setPage(id: FeedListId, posts: List<FeedPost>, nextCursor: String?) = step { life ->
        life.write(posts)
        life.core.setList(id, FeedListValues(posts.map { it.id }.distinct(), nextCursor), posts.map { it.values })
    }

    override fun appendPage(id: FeedListId, posts: List<FeedPost>, nextCursor: String?): Int = stepWith(0) { life ->
        val held = life.core.list(id)?.ids.orEmpty()
        val added = posts.map { it.id }.distinct().filterNot { it in held }
        life.write(posts)
        life.core.setList(id, FeedListValues(held + added, nextCursor), posts.map { it.values })
        // What the list kept of them: a hidden or gone one isn't a row.
        val listed = life.core.list(id)?.ids.orEmpty().toSet()
        added.count { it in listed }
    }

    override fun setList(id: FeedListId, ids: List<String>, nextCursor: String?) = step { life ->
        life.core.setList(id, FeedListValues(ids, nextCursor))
    }

    override fun upsertPosts(posts: List<FeedPost>) = step { life ->
        life.write(posts)
        life.core.upsert(posts.map { it.values })
    }

    override fun setComments(postId: String, comments: List<FeedComment>, nextCursor: String?) = step { life ->
        life.writeComments(comments)
        life.core.upsertComments(comments.map { it.values })
        life.core.setList(FeedListId.Comments(postId), FeedListValues(comments.map { it.id }.distinct().sorted(), nextCursor))
    }

    override fun appendComments(postId: String, comments: List<FeedComment>, nextCursor: String?): Int = stepWith(0) { life ->
        val list = FeedListId.Comments(postId)
        val held = life.core.list(list)?.ids.orEmpty()
        val added = comments.map { it.id }.distinct().filterNot { it in held }
        life.writeComments(comments)
        life.core.upsertComments(comments.map { it.values })
        life.core.setList(list, FeedListValues((held + added).sorted(), nextCursor))
        added.size
    }

    override fun setUnread(activity: Int?, notices: Int?) {
        synchronized(lock) {
            if (isEnded) return
            if (activity != null) _activityUnread.value = activity
            if (notices != null) _noticesUnread.value = notices
        }
    }

    override fun addNewPosts(ids: List<String>) = step { it.core.addNewPosts(ids) }

    override fun clearNewPosts() = step { it.core.clearNewPosts() }

    override fun show(list: FeedListId, reread: suspend () -> FeedReread): AutoCloseable {
        val owner = synchronized(lock) { ++lastOwner }
        step { life ->
            life.shownLists.getOrPut(list) { LinkedHashMap() }[owner] = reread
            life.core.showList(list, owner)
        }
        return closing {
            step { life ->
                life.shownLists[list]?.let { owners ->
                    owners -= owner
                    if (owners.isEmpty()) life.shownLists -= list
                }
                life.core.stopShowingList(list, owner)
            }
        }
    }

    override fun showPost(id: String): AutoCloseable {
        val owner = synchronized(lock) { ++lastOwner }
        step { life ->
            life.shownPosts.getOrPut(id) { mutableSetOf() } += owner
            life.core.showPost(id, owner)
        }
        return closing {
            step { life ->
                life.shownPosts[id]?.let { owners ->
                    owners -= owner
                    if (owners.isEmpty()) life.shownPosts -= id
                }
                life.core.stopShowingPost(id, owner)
            }
        }
    }

    override fun beginLike(id: String): Boolean = stepWith(false) { it.core.beginLike(id) }

    override fun setLikes(id: String, likes: FeedPostLikes) = step { it.core.setLikes(id, likes) }

    override fun endLike(id: String, outcome: FeedLikeOutcome) = step { it.core.endLike(id, outcome) }

    override fun setHidden(id: String, isHidden: Boolean) = step { it.core.setHidden(id, isHidden) }

    override fun removePost(id: String) = step { life ->
        life.core.removePost(id)
        life.posts -= id
    }

    override fun removeComment(id: String, postId: String) = step { life ->
        life.core.removeComment(id, postId)
        life.comments -= id
    }

    override suspend fun publish(text: String, key: String): FeedResult<FeedPost> {
        val answer = stepWith<CompletableDeferred<FeedResult<FeedPost>>?>(null) { life ->
            // A refused row's key takes the text first: an edited text never goes out under a key whose old text the server may have
            val sendKey = if (life.isRefused(key)) life.revise(key, text) else key
            // A second tap while it is on its way is the same send.
            life.postSends[sendKey]?.takeIf { it.isActive } ?: CompletableDeferred<FeedResult<FeedPost>>().also { answer ->
                life.postSends[sendKey] = answer
                life.postTexts[sendKey] = text
                life.errors -= sendKey
                life.core.publish(sendKey)
            }
        } ?: return FeedResult.Failure(FeedError.Transport)
        return answer.await()
    }

    override suspend fun retryPost(key: String): FeedResult<FeedPost>? {
        val answer = stepWith<CompletableDeferred<FeedResult<FeedPost>>?>(null) { life ->
            life.postSends[key]?.takeIf { it.isActive } ?: run {
                val answer = CompletableDeferred<FeedResult<FeedPost>>()
                if (!life.core.retryPost(key)) return@run null
                life.postSends[key] = answer
                life.errors -= key
                answer
            }
        } ?: return null
        return answer.await()
    }

    override fun discardPost(key: String) = step { life ->
        if (life.core.discardPost(key)) {
            life.postTexts -= key
            life.errors -= key
        }
    }

    override fun revisePendingPost(key: String, text: String): String = stepWith(key) { life ->
        if (life.isRefused(key)) life.revise(key, text) else key
    }

    override fun restorePendingPost(originalKey: String, originalText: String, from: String): Boolean = stepWith(false) { life ->
        if (!life.core.restorePost(originalKey, from)) return@stepWith false
        if (from != originalKey) {
            life.postTexts -= from
            life.errors.remove(from)?.let { life.errors[originalKey] = it }
        }
        life.postTexts[originalKey] = originalText
        true
    }

    override suspend fun sendComment(postId: String, text: String, replyTo: FeedComment?, key: String): FeedResult<FeedComment> {
        val answer = stepWith<CompletableDeferred<FeedResult<FeedComment>>?>(null) { life ->
            life.commentSends[key]?.takeIf { it.isActive } ?: CompletableDeferred<FeedResult<FeedComment>>().also { answer ->
                life.commentSends[key] = answer
                life.commentInputs[key] = CommentInput(text, replyTo)
                life.errors -= key
                life.core.sendComment(key, postId)
            }
        } ?: return FeedResult.Failure(FeedError.Transport)
        return answer.await()
    }

    override suspend fun retryComment(key: String): FeedResult<FeedComment>? {
        val answer = stepWith<CompletableDeferred<FeedResult<FeedComment>>?>(null) { life ->
            life.commentSends[key]?.takeIf { it.isActive } ?: run {
                val answer = CompletableDeferred<FeedResult<FeedComment>>()
                if (!life.core.retryComment(key)) return@run null
                life.commentSends[key] = answer
                life.errors -= key
                answer
            }
        } ?: return null
        return answer.await()
    }

    override fun discardComment(key: String) = step { life ->
        if (life.core.discardComment(key)) {
            life.commentInputs -= key
            life.errors -= key
        }
    }

    private fun closing(close: () -> Unit): AutoCloseable {
        val isClosed = AtomicBoolean()
        return AutoCloseable { if (!isClosed.getAndSet(true)) close() }
    }

    private inline fun step(block: (Life) -> Unit) = stepWith(Unit, block)

    /** Runs [block] as one step of the core and the content; what it asks for is performed after it. [ended] while the session is ended. */
    private inline fun <T> stepWith(ended: T, block: (Life) -> T): T {
        val life: Life
        val result = synchronized(lock) {
            if (isEnded) return ended
            life = this.life ?: Life().also { this.life = it }
            block(life).also { publish() }
        }
        life.asked.trySend(Unit)
        return result
    }

    /** [step], if [expected] still is the session's. */
    private inline fun stepOf(expected: Life, block: () -> Unit) {
        synchronized(lock) {
            if (life !== expected) return
            block()
            publish()
        }
        expected.asked.trySend(Unit)
    }

    private fun publish() {
        // Before the lists: a released post never shows under its id first and then under its key.
        _sentPostKeys.value = life?.sentPostKeys?.toImmutableMap() ?: persistentMapOf()
        listFlows.forEach { (id, flow) -> flow.value = currentList(id) }
        postFlows.forEach { (id, flow) -> flow.value = currentPost(id) }
        commentFlows.forEach { (id, flow) -> flow.value = currentComments(id) }
        pendingCommentFlows.forEach { (id, flow) -> flow.value = currentPendingComments(id) }
        val life = life
        _pendingPosts.value = life?.core?.pendingPosts().orEmpty()
            .map { PendingPost(it.key, life?.postTexts?.get(it.key).orEmpty(), it.delivery, life?.errors?.get(it.key)) }
            .toImmutableList()
        _newPostCount.value = life?.core?.newPostCount() ?: 0
        _syncLine.value = life?.core?.status()
        if (life == null) {
            _activityUnread.value = null
            _noticesUnread.value = null
        }
        life?.follow(followed(life))
    }

    /**
     * What the stream can change of what is on screen: the post values of every list collected, not only the lists. A flow nobody collects
     * is followed no more; its value is published anew when it is collected again.
     */
    private fun followed(life: Life): Set<FeedCoreView> = buildSet {
        add(FeedCoreView.Status)
        add(FeedCoreView.Pending)
        add(FeedCoreView.NewPosts)
        listFlows.collected().forEach { list ->
            add(FeedCoreView.List(list))
            life.core.list(list)?.ids?.forEach { add(FeedCoreView.Post(it)) }
        }
        postFlows.collected().forEach { add(FeedCoreView.Post(it)) }
        commentFlows.collected().forEach { add(FeedCoreView.List(FeedListId.Comments(it))) }
    }

    private fun <K> Map<K, MutableStateFlow<*>>.collected() = filterValues { it.subscriptionCount.value > 0 }.keys

    /** A flow of the store's, which the core is followed for while it is collected: its first collector and its last publish anew. */
    private fun <T> followedWhileCollected(initial: T) = MutableStateFlow(initial).also { flow ->
        sessionCoroutineScope.launch(dispatchers.io) {
            flow.subscriptionCount.map { it > 0 }.distinctUntilChanged().collect { synchronized(lock) { publish() } }
        }
    }

    /** A row whose content isn't held isn't shown. */
    private fun currentList(id: FeedListId): FeedList? {
        val life = life ?: return null
        val values = life.core.list(id) ?: return null
        val posts = values.ids.mapNotNull { postId -> life.posts[postId]?.let { content -> life.core.post(postId)?.let(content::with) ?: content } }
        return FeedList(posts.toImmutableList(), values.nextCursor, isStale = life.core.isStale(id))
    }

    private fun currentPost(id: String): FeedPostEntry {
        val life = life ?: return FeedPostEntry.NotHeld
        val values = life.core.post(id)
        val content = life.posts[id]
        return when {
            values?.state == FeedPostState.Gone -> FeedPostEntry.Gone
            content == null -> FeedPostEntry.NotHeld
            else -> FeedPostEntry.Held(values?.let(content::with) ?: content)
        }
    }

    private fun currentComments(postId: String): FeedCommentList? {
        val life = life ?: return null
        val values = life.core.list(FeedListId.Comments(postId)) ?: return null
        val comments = values.ids.mapNotNull { id ->
            val content = life.comments[id] ?: return@mapNotNull null
            // A reply to a comment deleted since loses what it replies to.
            if (content.replyTo != null && life.core.comment(id)?.replyTo == null) content.copy(replyTo = null) else content
        }
        return FeedCommentList(comments.toImmutableList(), values.nextCursor)
    }

    private fun currentPendingComments(postId: String): ImmutableList<PendingComment> {
        val life = life ?: return persistentListOf()
        return life.core.pendingComments().filter { it.postId == postId }.map {
            val input = life.commentInputs[it.key]
            PendingComment(it.key, postId, input?.text.orEmpty(), input?.replyTo, it.delivery, life.errors[it.key])
        }.toImmutableList()
    }

    private fun perform(life: Life, effect: FeedEffect) {
        when (effect) {
            is FeedEffect.ReadList -> life.scope.launch { readList(life, effect) }
            is FeedEffect.ReadPost -> life.scope.launch { readPost(life, effect.postId, effect.ticket) }
            is FeedEffect.ReadBadge -> life.scope.launch { readBadge(life, effect.badge, effect.ticket) }
            is FeedEffect.CreatePost -> life.scope.launch { createPost(life, effect.key, effect.ticket) }
            is FeedEffect.CreateComment -> life.scope.launch { createComment(life, effect.key, effect.postId, effect.ticket) }
            is FeedEffect.SaveDraft -> life.scope.launch { drafts.rekey(from = effect.previousKey, to = effect.key) }
            is FeedEffect.DeleteDraft -> life.scope.launch { drafts.delete(effect.key) }
        }
    }

    /**
     * A shown list is read by its screen, which writes what it read; the ticket is answered with whether it did. The newest screen is
     * asked; the next only when that one's scope is gone. A read that failed is the answer: asking each screen would read the same again.
     */
    private suspend fun readList(life: Life, effect: FeedEffect.ReadList) {
        val rereads = synchronized(lock) { life.shownLists[effect.list]?.values?.reversed().orEmpty() }
        var answer = FeedReread.Gone
        for (reread in rereads) {
            answer = guarded(FeedReread.Failed) { reread() }
            if (answer != FeedReread.Gone) break
        }
        val isRead = answer == FeedReread.Read
        stepOf(life) { life.core.finishList(effect.ticket) { if (isRead) FeedListAnswer.Kept else FeedListAnswer.Failed } }
    }

    private suspend fun readPost(life: Life, id: String, ticket: FeedTicket) {
        val result = guarded<FeedResult<FeedPost>>(FeedResult.Failure(FeedError.Transport)) { service.post(id, asked = false) }
        stepOf(life) {
            val answer = when (result) {
                is FeedResult.Success -> {
                    life.write(listOf(result.value))
                    FeedPostAnswer.Read(result.value.values)
                }
                is FeedResult.Failure -> if (result.error == FeedError.NotFound) FeedPostAnswer.NotFound else FeedPostAnswer.Failed
            }
            life.core.finishPost(ticket, answer)
        }
    }

    private suspend fun readBadge(life: Life, badge: FeedBadge, ticket: FeedTicket) {
        val unread = readUnread(badge)
        stepOf(life) {
            when (badge) {
                FeedBadge.Activity -> unread?.let { _activityUnread.value = it }
                FeedBadge.Notices -> unread?.let { _noticesUnread.value = it }
            }
            life.core.finishBadge(ticket, isRead = unread != null)
        }
    }

    /** A failed read keeps the last number: `null`. */
    private suspend fun readUnread(badge: FeedBadge): Int? = guarded(null) {
        when (badge) {
            FeedBadge.Activity -> service.activity(cursor = null, limit = FeedPageSize.BADGE, asked = false).getOrNull()?.unread
            FeedBadge.Notices -> service.notices(cursor = null, limit = FeedPageSize.BADGE, asked = false).getOrNull()?.unread
        }
    }

    private suspend fun createPost(life: Life, key: String, ticket: FeedTicket) {
        val text = synchronized(lock) { life.postTexts[key] }.orEmpty()
        val result = guarded<FeedResult<FeedPost>>(FeedResult.Failure(FeedError.Transport)) { service.createPost(text, key) }
        var waiting: CompletableDeferred<FeedResult<FeedPost>>? = null
        stepOf(life) {
            // In the step that shows the answer: a Retry once it shows is a send of its own, not a wait for this one.
            waiting = life.postSends.remove(key)
            val answer = when (result) {
                is FeedResult.Success -> {
                    life.write(listOf(result.value))
                    life.sentPostKeys[result.value.id] = key
                    life.postTexts -= key
                    FeedCreatePostAnswer.Made(result.value.values)
                }
                is FeedResult.Failure -> if (result.error == FeedError.IdempotencyKeyReused) {
                    // The earlier text was made: this one goes on under a new key, with its draft.
                    val newKey = newIdempotencyKey()
                    life.postTexts[newKey] = text
                    life.postTexts -= key
                    life.errors[newKey] = result.error
                    FeedCreatePostAnswer.KeyReused(newKey)
                } else {
                    life.errors[key] = result.error
                    FeedCreatePostAnswer.Failed(result.error.code)
                }
            }
            life.core.finishCreatePost(ticket, answer)
        }
        waiting?.complete(result)
        if (result.getOrNull()?.isFiltered == true) readNoticesBadge(life)
    }

    private suspend fun createComment(life: Life, key: String, postId: String, ticket: FeedTicket) {
        val input = synchronized(lock) { life.commentInputs[key] } ?: CommentInput("", null)
        val result = guarded<FeedResult<FeedComment>>(FeedResult.Failure(FeedError.Transport)) {
            service.createComment(postId, input.text, input.replyTo?.id, key)
        }
        var waiting: CompletableDeferred<FeedResult<FeedComment>>? = null
        stepOf(life) {
            waiting = life.commentSends.remove(key)
            val answer = when (result) {
                is FeedResult.Success -> {
                    life.writeComments(listOf(result.value))
                    life.commentInputs -= key
                    FeedCreateCommentAnswer.Made(result.value.values)
                }
                is FeedResult.Failure -> {
                    life.errors[key] = result.error
                    FeedCreateCommentAnswer.Failed(result.error.code)
                }
            }
            life.core.finishCreateComment(ticket, answer)
        }
        waiting?.complete(result)
        val comment = result.getOrNull()
        if (comment != null && (comment.state == FeedCommentState.Held || comment.isSensitive)) readNoticesBadge(life)
    }

    /** No push tells the author that the filter held their post or comment: the notices' count is read instead. */
    private fun readNoticesBadge(life: Life) {
        life.scope.launch {
            val unread = readUnread(FeedBadge.Notices) ?: return@launch
            stepOf(life) { _noticesUnread.value = unread }
        }
    }

    /** Whatever happens, the caller gets an answer; a cancellation goes on. */
    private suspend fun <T> guarded(failed: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The class only: a message can quote what was read.
        Timber.tag("Feed").e("A feed call broke: ${e.javaClass.simpleName}")
        failed
    }

    private val FeedPost.isFiltered: Boolean get() = state == FeedPostState.Held || content.isSensitive

    private data class CommentInput(val text: String, val replyTo: FeedComment?)

    /** What the store holds from the first thing asked of it to the end of the session's screens. */
    private inner class Life {
        val scope = sessionCoroutineScope.childScope(dispatchers.io, "FeedStore")
        val posts = HashMap<String, FeedPost>()
        val comments = HashMap<String, FeedComment>()
        val shownLists = LinkedHashMap<FeedListId, LinkedHashMap<Long, suspend () -> FeedReread>>()
        val shownPosts = LinkedHashMap<String, MutableSet<Long>>()
        val postTexts = HashMap<String, String>()
        val sentPostKeys = HashMap<String, String>()
        val commentInputs = HashMap<String, CommentInput>()
        val errors = HashMap<String, FeedError>()
        val postSends = HashMap<String, CompletableDeferred<FeedResult<FeedPost>>>()
        val commentSends = HashMap<String, CompletableDeferred<FeedResult<FeedComment>>>()

        private val effects = ArrayDeque<FeedEffect>()

        /** Wakes the coroutine that performs the effects. */
        val asked = Channel<Unit>(Channel.CONFLATED)

        /** The core changed by itself: what is shown is published again. */
        private val changed = Channel<Unit>(Channel.CONFLATED)
        private val watches = HashMap<FeedCoreView, AutoCloseable>()

        val core = coreFactory.create { taken ->
            synchronized(lock) { effects += taken }
            // A step of the store's wakes it when the step is over.
            if (!Thread.holdsLock(lock)) asked.trySend(Unit)
        }

        init {
            scope.launch {
                asked.consumeEach {
                    val taken = synchronized(lock) { effects.toList().also { effects.clear() } }
                    taken.forEach { perform(this@Life, it) }
                }
            }
            scope.launch {
                changed.consumeEach { synchronized(lock) { if (life === this@Life) publish() } }
            }
        }

        /** Under [lock]: follows [views], and only them. */
        fun follow(views: Set<FeedCoreView>) {
            (watches.keys - views).forEach { watches.remove(it)?.close() }
            (views - watches.keys).forEach { view -> watches[view] = core.watch(view) { changed.trySend(Unit) } }
        }

        fun write(read: List<FeedPost>) = read.forEach { posts[it.id] = it }

        /** Under [lock]: a pending post the server refused, not one on its way. */
        fun isRefused(key: String) = core.pendingPosts().any { it.key == key && it.delivery != FeedDelivery.Sending }

        /**
         * Under [lock]: the refused row with [text], and the key it is under (iOS `FeedStore.revise`). The SDK keeps a key never sent and
         * moves a sent one's new text to a key of its own; its refusal and a draft kept under the old key move with it, there and then (the
         * core leaves the draft to the app).
         */
        fun revise(key: String, text: String): String {
            if (postTexts[key] == text) return key
            val revised = core.revisePost(key, newIdempotencyKey())
            postTexts[revised] = text
            if (revised != key) {
                postTexts -= key
                errors.remove(key)?.let { errors[revised] = it }
                scope.launch { drafts.rekey(from = key, to = revised) }
            }
            return revised
        }

        fun writeComments(read: List<FeedComment>) = read.forEach { comments[it.id] = it }

        /** The sends that wait are answered: the session went, so nothing was learned of them. */
        fun end() {
            val (posts, comments) = synchronized(lock) { postSends.values.toList() to commentSends.values.toList() }
            posts.forEach { it.complete(FeedResult.Failure(FeedError.Transport)) }
            comments.forEach { it.complete(FeedResult.Failure(FeedError.Transport)) }
            scope.cancel()
            synchronized(lock) { watches.values.toList().also { watches.clear() } }.forEach { it.close() }
        }
    }
}
