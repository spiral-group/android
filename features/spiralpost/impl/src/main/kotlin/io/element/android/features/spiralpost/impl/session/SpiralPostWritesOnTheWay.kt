/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.events.sendLogDescription
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The writes of interactive posts on their way, per post (its room and event id), for as long as the person's session lives: they
 * outlive the post's live session (a card scrolled away, the room closed), which never restarts. A new session of the same post takes
 * them over ([hold]): their echo for its reader, their settling, their redaction. Their sends after the first (a write that may have been
 * sent, a lost write's resend, a lost event's redaction) run here, not in a session, and stop only when the write lands, fails for good,
 * the room is left, the post is gone, or the person signs out (this scope ends). Each post's writes are changed only under its [Post.lock].
 *
 * A write that may have been sent is sent again under the same transaction id, saying so (`mayHaveSent`, SDK spiral.26), within the
 * doubling wait: Rust then answers its event, an encryption refusal, or that it may have been sent again, never «not sent». Its own event
 * coming back, live or through a read, settles it in the session that shows the post, found by its transaction id (`settleReturnedWrite`).
 *
 * An encryption refusal is never asked about and never sent again (SDK spiral.28, the host contract on `RawSendError::MaybeSent`): the
 * write is let go and the room says its line ([Holder.refused]). A write that may have been sent and is then refused stops too, nothing
 * said of the move but the room's line as for any refusal (`spiral_apps.rs` host contract, step 6). If its event landed, it counts when it
 * arrives; if not, the move the post showed is gone when the fold reads the room.
 */
@SingleIn(SessionScope::class)
@Inject
class SpiralPostWritesOnTheWay(
    private val client: MatrixClient,
    @SessionCoroutineScope private val scope: CoroutineScope,
) {
    /** What the post's live session does for its writes on the way while it shows the post. */
    interface Holder {
        /** Of [eventIds], those back in the post's fold or heard redacted. */
        suspend fun backOrRedacted(eventIds: Collection<String>): Set<String>

        /** The post's state shown again, with the writes on the way replayed. Under [Post.lock]. */
        suspend fun publish()

        /** Tells the person their move didn't count; false when this session can no longer say it (it stopped), and nothing was said. */
        fun moveDidNotCount(): Boolean

        /** A move of the post was refused for encryption: the room says its line. */
        fun refused(refusal: SpiralRawSendException)
    }

    /** A write on its way, as the SDK numbered it and decided whom it mentions and what it answers; a resend is the SDK's own. */
    class Pending(val write: SpiralPendingWrite) {
        val seq get() = write.seq

        /** Once the room took it: the event coming back, or its redaction, takes it out. Under the post's lock. */
        @Volatile
        var eventId: String? = null
    }

    class Post internal constructor(val roomId: RoomId, val postEventId: EventId) {
        val lock = Mutex()

        /** Under [lock]. */
        val pending = mutableListOf<Pending>()

        /**
         * The live sessions showing the post, oldest first: one per timeline that shows it (the room, a thread, the pinned list), each live
         * while covered by another. Every one is shown the writes on the way; the newest says. Under [lock].
         */
        internal val holders = mutableListOf<Holder>()

        /** The newest session showing the post, if any. Under [lock]. */
        val holder: Holder? get() = holders.lastOrNull()

        // A move that didn't count while nobody held the post: the next session that takes it over says so. Under lock
        internal var untold = false

        // Out of the map: whoever holds this one takes the post's current one instead. Under lock
        internal var isForgotten = false
    }

    private sealed interface Joined {
        class Yes(val room: BaseRoom) : Joined

        data object Left : Joined

        // The client couldn't say: tried again later
        data object Unknown : Joined
    }

    private val posts = HashMap<Pair<RoomId, EventId>, Post>()

    /** The post's writes on the way, for a session that is about to show it. */
    fun of(roomId: RoomId, postEventId: EventId): Post = synchronized(posts) { posts.getOrPut(roomId to postEventId) { Post(roomId, postEventId) } }

    /** [holder] shows the post from now on: the writes on the way are its to replay. */
    suspend fun hold(roomId: RoomId, postEventId: EventId, holder: Holder): Post {
        while (true) {
            val post = of(roomId, postEventId)
            val held = post.lock.withLock {
                if (post.isForgotten) return@withLock false
                post.holders.remove(holder)
                post.holders += holder
                // Kept for the next session when this one stopped before it could say it
                if (post.untold && holder.moveDidNotCount()) post.untold = false
                true
            }
            if (held) return post
        }
    }

    /** [holder] no longer shows the post; its writes on the way go on here, and with any other session that still shows it. */
    suspend fun letGo(post: Post, holder: Holder) = post.lock.withLock {
        post.holders.remove(holder)
        forgetIfIdle(post)
    }

    // Under the post's lock
    private fun forgetIfIdle(post: Post) {
        if (post.holders.isNotEmpty() || post.untold || post.pending.isNotEmpty()) return
        synchronized(posts) {
            post.isForgotten = true
            posts.remove(post.roomId to post.postEventId, post)
        }
    }

    /**
     * [write] is in the room as [eventId]: known by it from now on, so the event coming back through the feed, or its redaction, ends its
     * replay; with nobody holding the post, the next session's first read settles it.
     */
    suspend fun landed(post: Post, write: Pending, eventId: EventId) {
        // Known by its event first, then asked about: one heard before is found here, one heard after finds the id
        val holder = post.lock.withLock {
            // A write already known by its event keeps it: a send still under way that answers a copy changes nothing (Rust's rule)
            if (write in post.pending && write.eventId == null) write.eventId = eventId.value
            post.holder
        } ?: return
        if (holder.backOrRedacted(listOf(eventId.value)).isEmpty()) return
        post.lock.withLock { if (post.pending.any { it.eventId == eventId.value }) post.holders.forEach { it.publish() } }
    }

    /**
     * Lets [write] go (the host contract): out of the writes on the way, its echo gone at the next fold, its `seq` free again, nothing kept
     * of it. Whole or not at all, a cancel or not: a write left on its way would show a move nobody else sees. [isTold]: the person hears
     * their move didn't count, from the newest session still showing the post, else from the next one that shows it unless the room was
     * [left]; never for an encryption refusal, which the room's line covers.
     */
    suspend fun letGoOf(post: Post, write: Pending, isTold: Boolean = false, left: Boolean = false) = withContext(NonCancellable) {
        post.lock.withLock {
            post.pending.remove(write)
            post.holders.forEach { it.publish() }
            // A session stopped but not yet let go can't say it: the next one down does, or the next one that shows the post
            if (isTold && post.holders.asReversed().none { it.moveDidNotCount() } && !left) post.untold = true
            forgetIfIdle(post)
        }
    }

    /** A move of the post refused for encryption: the newest session showing the post has its room say the line; none, nothing is said. */
    private suspend fun refused(post: Post, refusal: SpiralRawSendException) {
        val holder = post.lock.withLock { post.holder } ?: return Timber.i("A post's refused move had no room showing it to say the line")
        holder.refused(refusal)
    }

    /**
     * A write that may have been sent: sent again later under its id, saying so, which the server keeps as one event, until a send answers
     * its event, its event returns, or it is let go.
     */
    fun sendAgainLater(post: Post, write: Pending, content: String) {
        scope.launch { keepSending(post, write, content, tries = 1) }
    }

    /**
     * The lost [lostEventId] redacted, then [write]'s [content] sent exactly as the SDK built it, under its transaction id: Rust's order.
     * Neither is the post's to cancel: closing the post would drop the SDK's own retries with the call, and the person would never hear
     * their move didn't count.
     */
    fun redactThenResend(post: Post, write: Pending, lostEventId: String, content: String) {
        scope.launch {
            val room = joinedOrLeft(post) ?: run {
                Timber.w("A post's lost write found no joined room to be sent again in")
                return@launch letGoOf(post, write, isTold = true, left = true)
            }
            val resent = room.use {
                redact(it, lostEventId)
                if (isGone(post, it)) {
                    Timber.i("A post's lost write isn't sent again: the post is gone")
                    letGoOf(post, write)
                    Resent.Done
                } else {
                    resend(post, it, write, content, mayHaveSent = false)
                }
            }
            if (resent == Resent.MaybeSent) keepSending(post, write, content, tries = 1)
        }
    }

    /**
     * Redacts a lost event of ours: a lost move left in the room is its latest event, and every room list would show it as played. Closing
     * the post doesn't stop it.
     */
    fun redactLost(post: Post, eventId: String) {
        scope.launch {
            val room = joinedOrLeft(post) ?: return@launch Timber.w("A post's lost write found no joined room to be redacted in")
            room.use { redact(it, eventId) }
        }
    }

    /**
     * [write] sent again after a wait that doubles with each try up to [MAYBE_SENT_MAX_WAIT], while it may have been sent each time. Stops
     * when it is no longer on its way (landed and settled, or let go), when the person left the room, or when the post is gone; a room the
     * client couldn't look up is tried again with the next wait.
     */
    private suspend fun keepSending(post: Post, write: Pending, content: String, tries: Int) {
        var attempt = tries
        while (true) {
            delay(waitBefore(attempt++))
            // Settled, let go or its post gone; or in the room: its event came back under its transaction id
            if (post.lock.withLock { write !in post.pending || write.eventId != null }) return
            when (val joined = joinedRoom(post.roomId)) {
                Joined.Unknown -> Timber.w("A post's write that may have been sent found its room unknown for now; tried again later")
                Joined.Left -> {
                    Timber.i("A post's write that may have been sent isn't sent again: the room was left")
                    return letGoOf(post, write, isTold = true, left = true)
                }
                is Joined.Yes -> {
                    val resent = joined.room.use {
                        if (isGone(post, it)) {
                            Timber.i("A post's write that may have been sent isn't sent again: the post is gone")
                            letGoOf(post, write)
                            Resent.Done
                        } else {
                            resend(post, it, write, content, mayHaveSent = true)
                        }
                    }
                    if (resent == Resent.Done) return
                }
            }
        }
    }

    /**
     * The post's room while the person is in it, looked up again with the doubling wait for as long as the client can't say; none once they
     * left it.
     */
    private suspend fun joinedOrLeft(post: Post): BaseRoom? {
        var attempt = 1
        while (true) {
            when (val joined = joinedRoom(post.roomId)) {
                is Joined.Yes -> return joined.room
                Joined.Left -> return null
                Joined.Unknown -> {
                    Timber.w("A post's room is unknown for now; looked up again later")
                    delay(waitBefore(attempt++))
                }
            }
        }
    }

    /** Whether the post was redacted: only a read that says so counts; one that fails says nothing. */
    private suspend fun isGone(post: Post, room: BaseRoom): Boolean {
        val event = room.spiral.events.loadOrFetchEventWithRelations(post.postEventId, SpiralRelationType.REPLACEMENT).getOrNull() ?: return false
        return runCatchingExceptions {
            Json.parseToJsonElement(event.eventJson).jsonObject["unsigned"]?.jsonObject?.containsKey("redacted_because") == true
        }.getOrDefault(false)
    }

    /** How a resend went: done (landed, or let go), or may have been sent again. */
    private enum class Resent { Done, MaybeSent }

    /**
     * [write] sent again as [content], under its transaction id. [mayHaveSent] tells Rust an earlier send of it may have reached the server,
     * so it never answers «not sent» (SDK spiral.26). An encryption refusal lets it go, never sent again, and the room says its line: for a
     * write that may have been sent, nothing is said of the move (its event counts if it landed, and is gone from the post when the fold
     * reads the room if not), the one silent case; a lost write's resend is known not to count, and the person hears so too (as iOS).
     * Any other failure lets it go, and the person hears their move didn't count.
     */
    private suspend fun resend(post: Post, room: BaseRoom, write: Pending, content: String, mayHaveSent: Boolean): Resent {
        val result = try {
            room.spiral.events.sendRaw(SPIRAL_ACTION_EVENT_TYPE, content, write.write.transactionId, null, mayHaveSent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        result.fold(
            onSuccess = { eventId ->
                runCatchingExceptions { landed(post, write, eventId) }
                    .onFailure { Timber.w("A post's resent write couldn't be followed: ${it.javaClass.simpleName}") }
            },
            onFailure = {
                if (it is SpiralRawSendException.MaybeSent) {
                    Timber.i("A post's resent write may have been sent; it is sent again later")
                    return Resent.MaybeSent
                }
                // Its own event came back meanwhile, however this send ended: the move is in the room, nothing is let go or said
                if (post.lock.withLock { write.eventId != null }) {
                    Timber.i("A post's resent write had landed before its resend's answer; it is settled by its event")
                    return Resent.Done
                }
                if (it.isEncryptionRefusal()) {
                    Timber.i("A post's resent write was refused for encryption (${it.sendLogDescription}); it is let go, not sent again")
                    // A lost write's resend is known not to count, and is said so; a write that may have been sent may have counted
                    letGoOf(post, write, isTold = !mayHaveSent)
                    refused(post, it as SpiralRawSendException)
                } else {
                    Timber.w("A post's write couldn't be sent again: ${it.sendLogDescription}")
                    letGoOf(post, write, isTold = true)
                }
            },
        )
        return Resent.Done
    }

    /**
     * A room handle of its own for the post's room, while the person is still in it. The client knows a room the person left (its store
     * keeps it until forgotten): a redaction or a resend sent there is refused by the server and changes nothing, so none is sent.
     */
    private suspend fun joinedRoom(roomId: RoomId): Joined {
        val own = runCatchingExceptions { client.getRoom(roomId) }.getOrElse { return Joined.Unknown } ?: return Joined.Left
        if (own.info().currentUserMembership == CurrentUserMembership.JOINED) return Joined.Yes(own)
        own.destroy()
        return Joined.Left
    }

    /** Redacts a lost event of ours as a lost move; once more if that fails, then gives up. */
    private suspend fun redact(inRoom: BaseRoom, eventId: String) {
        val id = runCatchingExceptions { EventId(eventId) }.getOrElse { return }
        repeat(REDACT_ATTEMPTS) { attempt ->
            inRoom.spiral.events.redactLostMove(id).fold(
                onSuccess = { return },
                onFailure = { Timber.w("A post's lost write couldn't be redacted (attempt ${attempt + 1}): ${it.javaClass.simpleName}") },
            )
        }
    }

    companion object {
        /** A lost event's redaction: tried, once more if it fails, then given up. */
        const val REDACT_ATTEMPTS = 2

        /** A write that may have been sent is sent again after this, then after twice the wait each time, up to [MAYBE_SENT_MAX_WAIT]. */
        val MAYBE_SENT_FIRST_WAIT = 2.seconds
        val MAYBE_SENT_MAX_WAIT = 60.seconds
        private const val MAYBE_SENT_MAX_DOUBLINGS = 5

        internal fun waitBefore(tries: Int): Duration =
            minOf(MAYBE_SENT_FIRST_WAIT * (1 shl (tries - 1).coerceIn(0, MAYBE_SENT_MAX_DOUBLINGS)), MAYBE_SENT_MAX_WAIT)
    }
}
