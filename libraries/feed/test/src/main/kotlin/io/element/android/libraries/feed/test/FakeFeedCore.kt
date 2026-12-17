/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.core.FeedBadge
import io.element.android.libraries.feed.api.core.FeedCommentValues
import io.element.android.libraries.feed.api.core.FeedCore
import io.element.android.libraries.feed.api.core.FeedCoreFactory
import io.element.android.libraries.feed.api.core.FeedCoreView
import io.element.android.libraries.feed.api.core.FeedCreateCommentAnswer
import io.element.android.libraries.feed.api.core.FeedCreatePostAnswer
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedEffect
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.feed.api.core.FeedLikeOutcome
import io.element.android.libraries.feed.api.core.FeedListAnswer
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedListValues
import io.element.android.libraries.feed.api.core.FeedPostAnswer
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedPostValues
import io.element.android.libraries.feed.api.core.FeedTicket
import io.element.android.libraries.feed.api.core.PendingFeedComment
import io.element.android.libraries.feed.api.core.PendingFeedPost
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.platformsync.test.CoreDelivery

/**
 * A stand-in for the SDK's feed core (R1) in JVM tests, where its native library can't load: the stores' own tests need a core that
 * answers like one. Its default answers are the Kotlin model the app ran before R1, without the stream, and not the rules: those are the
 * SDK's and are tested there; a test that is about what the store does with an answer scripts it ([scriptedAnswer]). Like the SDK's,
 * [watch] tells only a change of its view, and what it asks for comes after the step, off the caller's stack, through [delivery].
 * [calls] is every call of the store's that changes something, in order. [markEverythingStale] stands for the stream saying changes were
 * missed, [status] for its line.
 */
class FakeFeedCore(
    private val effects: (List<FeedEffect>) -> Unit,
    private val delivery: CoreDelivery = CoreDelivery.onOwnThread(),
) : FeedCore {
    /** A call of the store's: its name and what it named first (a list, a post's id, a key, a ticket), if anything. */
    data class Call(val name: String, val subject: Any? = null)

    /** A read on its way. */
    private data class Read(
        val isCatchUp: Boolean,
        /** What it reads changed meanwhile: one more read after it. */
        val again: Boolean = false,
    )

    private data class PostRead(val read: Read, val factsVersion: Long?)

    private sealed interface Request {
        data class List(val list: FeedListId) : Request

        data class Post(val id: String) : Request

        data class Badge(val badge: FeedBadge) : Request

        data class CreatePost(val key: String) : Request

        data class CreateComment(val key: String) : Request
    }

    private val lock = Any()
    private val asked = mutableListOf<FeedEffect>()
    private val _calls = mutableListOf<Call>()

    /** Every call of the store's that changes something, in order. */
    val calls: List<Call> get() = synchronized(lock) { _calls.toList() }

    /**
     * Asked by [beginLike], [retryPost], [discardPost], [retryComment] and [discardComment] with the call's name and its id or key: an
     * answer is handed to the store as is, and the model does nothing for that call.
     */
    @Volatile var scriptedAnswer: ((call: String, subject: String) -> Boolean?)? = null

    private fun scripted(name: String, subject: String): Boolean? = scriptedAnswer?.invoke(name, subject)?.also {
        synchronized(lock) { _calls += Call(name, subject) }
    }

    private val posts = HashMap<String, FeedPostValues>()
    private val comments = HashMap<String, FeedCommentValues>()
    private val lists = LinkedHashMap<FeedListId, FeedListValues>()
    private val pendingPosts = mutableListOf<PendingFeedPost>()

    /** Every key a post was sent with: its text may be on the server. */
    private val sentPostKeys = HashSet<String>()
    private val pendingComments = mutableListOf<PendingFeedComment>()

    /** Published after Latest was read. */
    private val newPosts = HashSet<String>()

    /** Catch-up reads on their way. */
    private var catchUp = 0

    /** The facts' clock when each like on its way began. */
    private val likesInFlight = HashMap<String, Long>()
    private val facts = FeedFacts()
    private val staleLists = LinkedHashSet<FeedListId>()
    private val stalePosts = HashSet<String>()
    private val shownLists = LinkedHashMap<FeedListId, MutableSet<Long>>()

    /** Every list a screen showed this session, held or not: a change marks it, as its first page may predate the change. */
    private val seenLists = LinkedHashSet<FeedListId>()
    private val shownPosts = LinkedHashMap<String, MutableSet<Long>>()

    private val listReads = HashMap<FeedListId, Read>()
    private val postReads = HashMap<String, PostRead>()

    /** Badge reads on their way, each true once what it counts changed meanwhile: one more read after it. */
    private val badgeReads = HashMap<FeedBadge, Boolean>()

    /** Those read in this session. */
    private val badgesRead = HashSet<FeedBadge>()
    private val requests = HashMap<FeedTicket, Request>()
    private var lastTicket = 0L

    /** The line the stream would show. */
    var status: SyncLine? = null
        set(value) {
            field = value
            changed()
        }

    private class Watcher(val view: FeedCoreView, var last: Any?, val onChange: () -> Unit)

    private val watchers = mutableListOf<Watcher>()

    /** What is followed now. */
    val watched: List<FeedCoreView> get() = synchronized(lock) { watchers.map { it.view } }

    override fun status(): SyncLine? = status

    override fun watch(view: FeedCoreView, onChange: () -> Unit): AutoCloseable {
        val watcher = synchronized(lock) { Watcher(view, valueOf(view), onChange).also { watchers += it } }
        onChange()
        return AutoCloseable { synchronized(lock) { watchers -= watcher } }
    }

    private fun valueOf(view: FeedCoreView): Any? = when (view) {
        is FeedCoreView.List -> list(view.list) to isStale(view.list)
        is FeedCoreView.Post -> post(view.id)
        FeedCoreView.Pending -> pendingPosts() to pendingComments()
        FeedCoreView.NewPosts -> newPostCount()
        FeedCoreView.Status -> status
    }

    /** Each watcher whose view changed hears of it once. */
    private fun changed() = synchronized(lock) {
        watchers.filter { watcher ->
            val value = valueOf(watcher.view)
            (value != watcher.last).also { if (it) watcher.last = value }
        }
    }.forEach { it.onChange() }

    override fun post(id: String): FeedPostValues? = synchronized(lock) { posts[id] }

    override fun comment(id: String): FeedCommentValues? = synchronized(lock) { comments[id] }

    override fun list(list: FeedListId): FeedListValues? = synchronized(lock) { lists[list] }

    override fun pendingPosts(): List<PendingFeedPost> = synchronized(lock) { pendingPosts.toList() }

    override fun pendingComments(): List<PendingFeedComment> = synchronized(lock) { pendingComments.toList() }

    override fun newPostCount(): Int = synchronized(lock) { newPosts.size.coerceAtMost(NEW_POSTS_CAP) }

    override fun isStale(list: FeedListId): Boolean = synchronized(lock) { list in staleLists }

    override fun upsert(posts: List<FeedPostValues>) = step("upsert", posts.map { it.id }) { write(posts) }

    override fun upsertComments(comments: List<FeedCommentValues>) = step("upsertComments", comments.map { it.id }) { writeComments(comments) }

    override fun setList(list: FeedListId, values: FeedListValues, posts: List<FeedPostValues>) = step("setList", list) {
        write(posts)
        writeList(list, values)
    }

    override fun addNewPosts(ids: List<String>) = step("addNewPosts", ids) { writeNewPosts(ids) }

    override fun clearNewPosts() = step("clearNewPosts", null) { newPosts.clear() }

    override fun showList(list: FeedListId, owner: Long) = step("showList", list) {
        seenLists += list
        shownLists.getOrPut(list) { mutableSetOf() } += owner
        rereadListIfShown(list)
    }

    override fun stopShowingList(list: FeedListId, owner: Long) = step("stopShowingList", list) {
        val owners = shownLists[list] ?: return@step
        owners -= owner
        if (owners.isEmpty()) shownLists -= list
    }

    override fun showPost(postId: String, owner: Long) = step("showPost", postId) {
        shownPosts.getOrPut(postId) { mutableSetOf() } += owner
        rereadPostIfShown(postId)
    }

    override fun stopShowingPost(postId: String, owner: Long) = step("stopShowingPost", postId) {
        val owners = shownPosts[postId] ?: return@step
        owners -= owner
        if (owners.isEmpty()) shownPosts -= postId
    }

    /** The stream said changes were missed. */
    fun markEverythingStale() = step("markEverythingStale", null) {
        // What was said is no newer than the reads that follow.
        facts.clear()
        staleLists += lists.keys
        staleLists += shownLists.keys
        staleLists += seenLists
        stalePosts += posts.keys
        shownLists.keys.forEach { rereadListIfShown(it, isCatchUp = true) }
        // A post in a list being read comes with it.
        shownPosts.keys
            .filter { post -> shownLists.keys.none { holds(it, post) } }
            .forEach { rereadPostIfShown(it, isCatchUp = true) }
        // A badge on its way may have been answered before what was missed: read once more after it
        FeedBadge.entries
            .filter { it.list !in shownLists }
            .forEach(::rereadBadge)
    }

    /**
     * The stream said who is blocked changed (Rust's `FeedChange::Blocks`): every list held, shown or once shown is marked, and Activity
     * for the bell, also when it was never held; never Notices.
     */
    fun blocksChanged() = step("blocksChanged", null) {
        (lists.keys + shownLists.keys + seenLists + FeedListId.Activity)
            .filter { it != FeedListId.Notices }
            .forEach(::markListStale)
    }

    override fun finishList(ticket: FeedTicket, answer: (held: FeedListValues?) -> FeedListAnswer) = step("finishList", ticket) {
        val list = (requests[ticket] as? Request.List)?.list ?: return@step
        requests -= ticket
        val read = listReads.remove(list) ?: return@step
        endCatchUp(read)
        when (val answered = answer(lists[list])) {
            is FeedListAnswer.Read -> {
                write(answered.posts)
                writeComments(answered.comments)
                writeList(list, answered.list)
                writeNewPosts(answered.newPosts)
            }
            FeedListAnswer.Kept -> Unit
            // Read when it next shows; what is shown stays.
            FeedListAnswer.Failed -> staleLists += list
        }
        if (read.again) {
            staleLists += list
            rereadListIfShown(list)
        }
    }

    override fun finishPost(ticket: FeedTicket, answer: FeedPostAnswer) = step("finishPost", ticket) {
        val id = (requests[ticket] as? Request.Post)?.id ?: return@step
        requests -= ticket
        val postRead = postReads.remove(id) ?: return@step
        endCatchUp(postRead.read)
        when (answer) {
            is FeedPostAnswer.Read -> {
                // Newer than what was said before it started, not than what was said since.
                if (facts[id]?.version == postRead.factsVersion) {
                    if (id in likesInFlight) facts[id]?.keepLikeOver(answer.post.counts) else facts.remove(id)
                }
                write(listOf(answer.post))
            }
            // No fact: it may be a block that the person lifts later.
            FeedPostAnswer.NotFound -> posts[id]?.let { post ->
                posts[id] = post.copy(state = FeedPostState.Gone)
                removeFromLists(id, keepingOwn = false)
            }
            FeedPostAnswer.Failed -> Unit
        }
        if (postRead.read.again) {
            stalePosts += id
            rereadPostIfShown(id)
        }
    }

    override fun finishBadge(ticket: FeedTicket, isRead: Boolean) = step("finishBadge", ticket) {
        val badge = (requests[ticket] as? Request.Badge)?.badge ?: return@step
        requests -= ticket
        val again = badgeReads.remove(badge) == true
        if (isRead) badgesRead += badge
        if (again && badge.list !in shownLists) readBadge(badge)
    }

    override fun beginLike(postId: String): Boolean = scripted("beginLike", postId) ?: step("beginLike", postId) {
        if (postId in likesInFlight) return@step false
        likesInFlight[postId] = facts.clock
        true
    }

    override fun setLikes(postId: String, likes: FeedPostLikes) = step("setLikes", postId) { writeLikes(postId, likes) }

    override fun endLike(postId: String, outcome: FeedLikeOutcome) = step("endLike", postId) {
        val began = likesInFlight.remove(postId) ?: return@step
        val likes = when (outcome) {
            is FeedLikeOutcome.Answered -> {
                // Recorded, so that a read in flight doesn't undo it, but not over what was said since the like began.
                facts.record(postId) {
                    if (it.likedVersion <= began) it.setLiked(outcome.likes.isLiked)
                    val counts = it.counts
                    if (it.countsVersion <= began && counts != null) it.setCounts(counts.copy(likes = outcome.likes.likes))
                }
                outcome.likes
            }
            is FeedLikeOutcome.Refused -> outcome.rollback
        }
        writeLikes(postId, facts[postId]?.likesSaidSince(began, likes) ?: likes)
    }

    override fun setHidden(postId: String, isHidden: Boolean) = step("setHidden", postId) {
        facts.record(postId) { it.isHidden = isHidden }
        val post = posts[postId]?.copy(isHidden = isHidden)
        if (post != null) posts[postId] = post
        if (isHidden) {
            removeFromLists(postId, keepingOwn = true)
        } else {
            // Its place may be on any page: the lists are read again.
            markListStale(FeedListId.Latest)
            if (post != null) markListStale(FeedListId.Author(post.authorId))
        }
    }

    override fun removePost(postId: String) = step("removePost", postId) {
        facts.record(postId) { it.state = FeedPostState.Gone }
        removeFromLists(postId, keepingOwn = false)
        posts -= postId
        newPosts -= postId
    }

    override fun publish(key: String) = step("publish", key) { sendPost(key) }

    override fun retryPost(key: String): Boolean = scripted("retryPost", key) ?: step("retryPost", key) {
        val isFailed = pendingPosts.any { it.key == key && it.delivery != FeedDelivery.Sending }
        if (isFailed) sendPost(key)
        isFailed
    }

    override fun discardPost(key: String): Boolean = scripted("discardPost", key) ?: step("discardPost", key) {
        val isDiscarded = pendingPosts.removeAll { it.key == key && it.delivery != FeedDelivery.Sending }
        // As feed.rs `discard_post`: a key given up on is no longer one that was sent
        if (isDiscarded) sentPostKeys -= key
        if (isDiscarded) asked += FeedEffect.DeleteDraft(key)
        isDiscarded
    }

    // As feed.rs `revise_post`: only a key that was sent moves, and the lists that may hold its post are read again
    override fun revisePost(key: String, newKey: String): String = step("revisePost", key) {
        val index = pendingPosts.indexOfFirst { it.key == key && it.delivery != FeedDelivery.Sending }
        if (index < 0 || key !in sentPostKeys) return@step key
        pendingPosts[index] = pendingPosts[index].copy(key = newKey)
        markListStale(FeedListId.Latest)
        markListStale(FeedListId.OwnPosts)
        newKey
    }

    override fun restorePost(original: String, from: String): Boolean = step("restorePost", from) {
        val index = pendingPosts.indexOfFirst { it.key == from && it.delivery != FeedDelivery.Sending }
        if (index >= 0) pendingPosts[index] = pendingPosts[index].copy(key = original)
        index >= 0
    }

    override fun finishCreatePost(ticket: FeedTicket, answer: FeedCreatePostAnswer) = step("finishCreatePost", ticket) {
        val key = (requests[ticket] as? Request.CreatePost)?.key ?: return@step
        requests -= ticket
        when (answer) {
            is FeedCreatePostAnswer.Made -> {
                val post = answer.post
                pendingPosts.removeAll { it.key == key }
                asked += FeedEffect.DeleteDraft(key)
                write(listOf(post))
                insertAtTop(post.id, FeedListId.OwnPosts)
                if (post.state == FeedPostState.Visible) insertAtTop(post.id, FeedListId.Latest)
            }
            is FeedCreatePostAnswer.KeyReused -> {
                // The earlier text was made: it is read in.
                markListStale(FeedListId.Latest)
                markListStale(FeedListId.OwnPosts)
                replacePendingPost(key, PendingFeedPost(answer.newKey, FeedDelivery.Failed(FeedFailureCode.IdempotencyKeyReused)))
                asked += FeedEffect.SaveDraft(key = answer.newKey, previousKey = key)
            }
            is FeedCreatePostAnswer.Failed -> replacePendingPost(key, PendingFeedPost(key, FeedDelivery.Failed(answer.code)))
        }
    }

    override fun sendComment(key: String, postId: String) = step("sendComment", key) { sendCommentNow(key, postId) }

    override fun retryComment(key: String): Boolean = scripted("retryComment", key) ?: step("retryComment", key) {
        val failed = pendingComments.firstOrNull { it.key == key && it.delivery != FeedDelivery.Sending }
        if (failed != null) sendCommentNow(key, failed.postId)
        failed != null
    }

    override fun discardComment(key: String): Boolean = scripted("discardComment", key) ?: step("discardComment", key) {
        pendingComments.removeAll { it.key == key && it.delivery != FeedDelivery.Sending }
    }

    override fun finishCreateComment(ticket: FeedTicket, answer: FeedCreateCommentAnswer) = step("finishCreateComment", ticket) {
        val key = (requests[ticket] as? Request.CreateComment)?.key ?: return@step
        requests -= ticket
        val index = pendingComments.indexOfFirst { it.key == key }
        if (index < 0) return@step
        when (answer) {
            is FeedCreateCommentAnswer.Made -> addComment(answer.comment, pendingComments.removeAt(index).postId)
            is FeedCreateCommentAnswer.Failed -> pendingComments[index] = pendingComments[index].copy(delivery = FeedDelivery.Failed(answer.code))
        }
    }

    override fun removeComment(commentId: String, postId: String) = step("removeComment", commentId) {
        val list = FeedListId.Comments(postId)
        lists[list]?.let { lists[list] = it.copy(ids = it.ids - commentId) }
        val removed = comments.remove(commentId)
        comments.replaceAll { _, reply -> if (reply.replyTo == commentId) reply.copy(replyTo = null) else reply }
        if (removed?.isVisible == true) addToComments(postId, -1)
    }

    /** Runs [block] as the step [name]; what it asked for is delivered after it, in order, off the caller's stack. */
    private inline fun <T> step(name: String, subject: Any?, block: () -> T): T {
        val taken: List<FeedEffect>
        val result: T
        synchronized(lock) {
            _calls += Call(name, subject)
            result = block()
            taken = asked.toList()
            asked.clear()
            // Under the lock (it only enqueues): batches of steps on two threads are delivered in the order of the steps
            if (taken.isNotEmpty()) delivery.handOver(taken, effects)
        }
        changed()
        return result
    }

    private fun write(read: List<FeedPostValues>) {
        for (post in read) {
            var merged = facts[post.id]?.applyTo(post) ?: post
            if (post.id in likesInFlight) {
                posts[post.id]?.let { merged = merged.withLikes(it.likes) }
            }
            stalePosts -= post.id
            posts[post.id] = merged
        }
    }

    private fun writeComments(read: List<FeedCommentValues>) {
        read.forEach { comments[it.id] = it }
    }

    /**
     * Only a read the core starts clears a mark: a page written while its list is stale may predate the change. Off screen, its badge was
     * set from before the change too, so it is read again.
     */
    private fun writeList(list: FeedListId, values: FeedListValues) {
        val ids = values.ids.filter { isListable(it, list) }
        if (list !in shownLists && list in staleLists) badgeOf(list)?.let(::rereadBadge)
        // What the person sees now is read: the pill counts from here.
        if (list == FeedListId.Latest) newPosts -= ids.toSet()
        lists[list] = values.copy(ids = ids)
    }

    private fun writeNewPosts(ids: List<String>) {
        for (id in ids) {
            if (newPosts.size < NEW_POSTS_KEPT && !holds(FeedListId.Latest, id)) newPosts += id
        }
    }

    private fun writeLikes(postId: String, likes: FeedPostLikes) {
        posts[postId]?.let { posts[postId] = it.withLikes(likes) }
    }

    private fun sendPost(key: String) {
        sentPostKeys += key
        val index = pendingPosts.indexOfFirst { it.key == key }
        val pending = PendingFeedPost(key, FeedDelivery.Sending)
        if (index < 0) pendingPosts.add(0, pending) else pendingPosts[index] = pending
        asked += FeedEffect.CreatePost(key, request(Request.CreatePost(key)))
    }

    private fun replacePendingPost(key: String, pending: PendingFeedPost) {
        val index = pendingPosts.indexOfFirst { it.key == key }
        if (index >= 0) pendingPosts[index] = pending
    }

    private fun sendCommentNow(key: String, postId: String) {
        val index = pendingComments.indexOfFirst { it.key == key }
        if (index < 0) {
            pendingComments += PendingFeedComment(key, postId, FeedDelivery.Sending)
        } else {
            pendingComments[index] = pendingComments[index].copy(delivery = FeedDelivery.Sending)
        }
        asked += FeedEffect.CreateComment(key, postId, request(Request.CreateComment(key)))
    }

    /** The server's copy, in its place; a visible one counts on the post for now. */
    private fun addComment(comment: FeedCommentValues, postId: String) {
        val isNew = comments.put(comment.id, comment) == null
        if (isNew && comment.isVisible) addToComments(postId, 1)
        val list = FeedListId.Comments(postId)
        lists[list]?.takeIf { comment.id !in it.ids }?.let {
            lists[list] = it.copy(ids = (it.ids + comment.id).sorted())
        }
    }

    private fun addToComments(postId: String, change: Int) {
        val post = posts[postId] ?: return
        val count = (post.counts.comments + change).coerceAtLeast(0)
        posts[postId] = post.copy(counts = post.counts.copy(comments = count))
    }

    private fun request(request: Request): FeedTicket {
        lastTicket += 1
        return FeedTicket(lastTicket).also { requests[it] = request }
    }

    private fun endCatchUp(read: Read) {
        if (read.isCatchUp) catchUp -= 1
    }

    private fun holds(list: FeedListId, postId: String): Boolean = lists[list]?.ids?.contains(postId) == true

    private fun isPostShown(postId: String): Boolean = postId in shownPosts || shownLists.keys.any { holds(it, postId) }

    /** Latest and an author's list hold visible posts the person has not hidden; their own list every state they can see. */
    private fun isListable(postId: String, list: FeedListId): Boolean {
        val post = posts[postId] ?: return true
        return when (list) {
            FeedListId.Latest,
            is FeedListId.Author -> post.state == FeedPostState.Visible && !post.isHidden
            FeedListId.OwnPosts -> post.state != FeedPostState.Gone
            is FeedListId.Comments,
            is FeedListId.Likers,
            FeedListId.Activity,
            FeedListId.Notices -> true
        }
    }

    /** A list no screen showed and nobody read isn't marked: it is read when it opens. Off screen, its badge is read again. */
    private fun markListStale(list: FeedListId) {
        val isShown = list in shownLists
        if (!isShown) badgeOf(list)?.let(::rereadBadge)
        if (isShown || list in lists || list in seenLists) {
            staleLists += list
            rereadListIfShown(list)
        }
    }

    private fun rereadListIfShown(list: FeedListId, isCatchUp: Boolean = false) {
        if (list !in staleLists || list !in shownLists) return
        listReads[list]?.let {
            listReads[list] = it.copy(again = true)
            return
        }
        staleLists -= list
        listReads[list] = Read(isCatchUp)
        if (isCatchUp) catchUp += 1
        asked += FeedEffect.ReadList(list, request(Request.List(list)))
    }

    /** The post stays stale until it is written. */
    private fun rereadPostIfShown(postId: String, isCatchUp: Boolean = false) {
        if (postId !in stalePosts || !isPostShown(postId)) return
        postReads[postId]?.let {
            postReads[postId] = it.copy(read = it.read.copy(again = true))
            return
        }
        postReads[postId] = PostRead(Read(isCatchUp), factsVersion = facts[postId]?.version)
        if (isCatchUp) catchUp += 1
        asked += FeedEffect.ReadPost(postId, request(Request.Post(postId)))
    }

    /** A read of the badge, unless one is on its way. */
    private fun readBadge(badge: FeedBadge) {
        if (badge in badgeReads) return
        badgeReads[badge] = false
        asked += FeedEffect.ReadBadge(badge, request(Request.Badge(badge)))
    }

    /** What the badge counts changed: a read now, or one more after the read on its way. */
    private fun rereadBadge(badge: FeedBadge) {
        if (badge in badgeReads) badgeReads[badge] = true else readBadge(badge)
    }

    private fun badgeOf(list: FeedListId): FeedBadge? = FeedBadge.entries.find { it.list == list }

    private fun removeFromLists(postId: String, keepingOwn: Boolean) {
        lists.replaceAll { list, values ->
            val holdsPosts = list == FeedListId.Latest || list is FeedListId.Author || list == FeedListId.OwnPosts && !keepingOwn
            if (holdsPosts) values.copy(ids = values.ids - postId) else values
        }
    }

    private fun insertAtTop(postId: String, list: FeedListId) {
        val values = lists[list] ?: return
        if (postId !in values.ids) lists[list] = values.copy(ids = listOf(postId) + values.ids)
    }

    private companion object {
        const val NEW_POSTS_CAP = 99

        /** Beyond them the pill counts no more, and shows its cap all the same. */
        const val NEW_POSTS_KEPT = 1_000
    }
}

/** Makes a [FakeFeedCore] for each life of a store, and keeps them: [latest] is the one in use. */
class FakeFeedCoreFactory(
    val delivery: CoreDelivery = CoreDelivery.onOwnThread(),
) : FeedCoreFactory {
    val cores = mutableListOf<FakeFeedCore>()
    val latest: FakeFeedCore get() = cores.last()

    override fun create(effects: (List<FeedEffect>) -> Unit): FeedCore = FakeFeedCore(effects, delivery).also { cores += it }
}
