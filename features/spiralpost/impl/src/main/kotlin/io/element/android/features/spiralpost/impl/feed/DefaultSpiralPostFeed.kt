/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.feed

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralPostFeed
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralObservedEvent
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The room's actions of interactive posts, routed to the posts on screen (I2 handoff § 2, iOS `SpiralAppActionFeed`), and their
 * [DefaultSpiralPostReader]s, shared by the posts' cards and their live sessions.
 *
 * - It listens to `com.spiral.app.action` and `m.room.encrypted`: a redacted action stays `m.room.encrypted` for good on a phone that never
 *   decrypted it, and `/relations` lists no redacted action, so this feed is the only way a post hears of one. A batch that fails to
 *   route is logged and the feed goes on; a feed that fails listens again.
 * - An action goes to the post it names. A redaction names none: it goes to every post, and the last [MAX_REDACTIONS] are kept for posts
 *   that open later, the `m.room.encrypted` ones dropped first.
 * - An event that couldn't be decrypted is skipped (it comes again decrypted), unless it is a redacted one, which never will.
 * - A reader lives while a card shows it or a session holds it ([acquire], [release]: one count for both), and its post is shown to the
 *   SDK's read schedule for as long; the [MAX_IDLE_READERS] last ones put away are kept for a card that comes back, the rest closed. All
 *   are closed when the room closes, and none is made after.
 * - The feed is live ([isLive]) from a batch received until the subscription fails or ends.
 */
@SingleIn(RoomScope::class)
@ContributesBinding(RoomScope::class)
class DefaultSpiralPostFeed(
    private val room: BaseRoom,
    private val posts: SpiralAppPosts,
    private val dispatchers: CoroutineDispatchers,
    timeSource: TimeSource,
) : SpiralPostFeed {
    // A read's freshness, on a clock that never jumps
    private val origin = timeSource.markNow()

    private val scope: CoroutineScope get() = room.roomCoroutineScope
    private val lock = Mutex()
    private val readers = mutableMapOf<EventId, Held>()

    // Put away, oldest first
    private val idle = LinkedHashSet<EventId>()
    private val typedRedactions = LinkedHashMap<String, String>()
    private val encryptedRedactions = LinkedHashMap<String, String>()
    private var listening: Job? = null
    private var isClosed = false

    private val heardRedactions = MutableSharedFlow<String>(extraBufferCapacity = MAX_REDACTIONS_IN_FLIGHT)
    private val heardActions = MutableSharedFlow<String>(extraBufferCapacity = MAX_ACTIONS_IN_FLIGHT)

    // The last actions routed, by id, oldest first
    private val routedActions = LinkedHashSet<String>()

    /**
     * The events redacted, by id, as the feed hears them (after it kept them and gave them to the readers): a session whose own write
     * was redacted before it was numbered drops its echo, which no `seq` the room shows would ever take back.
     */
    val redactions: SharedFlow<String> = heardRedactions.asSharedFlow()

    /**
     * The actions back in their post's fold, by id: heard live and taken by its reader, or brought in by a read of the post (a limited
     * sync carries no live event). A session's own write among them is no longer on its way. Which writes on the way still change the
     * echo is the fold's to say; this only says which are back.
     */
    val actions: SharedFlow<String> = heardActions.asSharedFlow()

    /**
     * Those of [eventIds] back in their post's fold, live or by a read (among the last [MAX_ROUTED_ACTIONS]), or heard redacted (among
     * the last [MAX_REDACTIONS]). A redaction is kept before the readers get it, an action only once its fold took it: a write on its way
     * leaves the echo once the fold holds it, and a redacted one before the fold frees its `seq`.
     */
    suspend fun backOrRedacted(eventIds: Collection<String>): Set<String> = lock.withLock {
        eventIds.filterTo(mutableSetOf()) { it in routedActions || it in typedRedactions || it in encryptedRedactions }
    }

    /** Whether the room's subscription has delivered since it last failed or ended. */
    @Volatile
    var isLive = false
        private set

    // Closing outlives the room: readers evicted as it closes are still closed
    private val closing = CoroutineScope(dispatchers.computation)

    private class Held(val reader: DefaultSpiralPostReader, var shown: Int)

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion {
            // The room closed: the readers' native memory goes with it, under the lock and off the main thread
            closing.launch {
                val all = lock.withLock {
                    isClosed = true
                    readers.values.map(Held::reader).also {
                        readers.clear()
                        idle.clear()
                    }
                }
                all.forEach { it.close() }
            }
        }
    }

    /**
     * The reader of [postEventId] for a card now shown, made the first time, with the redactions heard before it. Counted at once; each
     * call that returns is paired with a [release], and one cancelled before it returns counts nothing.
     */
    override suspend fun acquire(postEventId: EventId, language: String): DefaultSpiralPostReader {
        val reader = lock.withLock {
            // A reader made now would be nobody's to close
            if (isClosed) throw CancellationException("The room is closed")
            idle.remove(postEventId)
            startListening()
            val held = readers.getOrPut(postEventId) { Held(newReader(postEventId, language), shown = 0) }
            held.shown++
            // Told under the lock, so a release racing it is never told first
            if (held.shown == 1) withContext(NonCancellable) { held.reader.show() }
            held.reader
        }
        try {
            reader.setLanguage(language)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { release(postEventId) }
            throw e
        }
        return reader
    }

    /** The card of [postEventId] isn't shown any more, or its session stopped. */
    override suspend fun release(postEventId: EventId) {
        val evicted = lock.withLock {
            val held = readers[postEventId] ?: return
            held.shown--
            if (held.shown > 0) return
            withContext(NonCancellable) { held.reader.hide() }
            idle += postEventId
            val evicted = idle.take((idle.size - MAX_IDLE_READERS).coerceAtLeast(0))
            evicted.mapNotNull { id ->
                idle.remove(id)
                readers.remove(id)?.reader
            }
        }
        if (evicted.isNotEmpty()) closing.launch { evicted.forEach { it.close() } }
    }

    override fun personAsked(postEventId: EventId) {
        scope.launch { lock.withLock { readers[postEventId]?.reader }?.personAsked() }
    }

    private suspend fun newReader(postEventId: EventId, language: String): DefaultSpiralPostReader {
        val fold = posts.newPostReader(postEventId, room.sessionId)
        val reader = DefaultSpiralPostReader(
            postEventId = postEventId,
            events = room.spiral.events,
            fold = fold,
            language = language,
            scope = scope,
            nowMillis = { origin.elapsedNow().inWholeMilliseconds },
            isFeedLive = { isLive },
            onReadBack = ::keepRead,
        )
        try {
            val kept = typedRedactions.values + encryptedRedactions.values
            if (kept.isNotEmpty()) reader.absorbLive(kept)
        } catch (e: CancellationException) {
            // Never stored: closed here, or nobody would
            withContext(NonCancellable + dispatchers.computation) { reader.close() }
            throw e
        }
        return reader
    }

    // Under the lock
    private fun startListening() {
        if (listening != null) return
        val job = scope.launch {
            // The flow never ends by its own account; if it does, it is listened to again
            while (isActive) {
                room.spiral.events.observe(setOf(SPIRAL_ACTION_EVENT_TYPE, ENCRYPTED_EVENT_TYPE))
                    .retryWhen { cause, attempt ->
                        isLive = false
                        Timber.w("The posts' feed failed (${cause.javaClass.simpleName}); listening again")
                        delay((1L shl attempt.coerceAtMost(5).toInt()).seconds)
                        true
                    }
                    .collect { batch ->
                        isLive = true
                        try {
                            route(batch)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.w("Couldn't route a batch of the posts' feed: ${e.javaClass.simpleName}")
                        }
                    }
                isLive = false
                Timber.w("The posts' feed ended; listening again")
                delay(1.seconds)
            }
        }
        listening = job
        job.invokeOnCompletion { scope.launch { lock.withLock { if (listening === job) listening = null } } }
    }

    private suspend fun route(batch: List<SpiralObservedEvent>) {
        val byPost = mutableMapOf<String, MutableList<String>>()
        val idsByPost = mutableMapOf<String, MutableList<String>>()
        val redacted = mutableListOf<String>()
        val redactedIds = mutableListOf<String>()
        for (event in batch) {
            val redaction = posts.redaction(event.eventJson).getOrElse {
                Timber.w("Couldn't read an event of the posts' feed: ${it.javaClass.simpleName}")
                continue
            }
            when {
                redaction != null -> {
                    redacted += event.eventJson
                    redactedIds += redaction.eventId
                    lock.withLock { keep(redaction.eventId, event.eventJson, redaction.isAction) }
                }
                // It comes again once it is decrypted
                event.isUnableToDecrypt -> Unit
                else -> posts.actionPostId(event.eventJson).getOrNull()?.let {
                    byPost.getOrPut(it, ::mutableListOf) += event.eventJson
                    idsByPost.getOrPut(it, ::mutableListOf) += event.eventId.value
                }
            }
        }
        val targets = lock.withLock { readers.mapValues { it.value.reader } }
        // Back only where a fold took them: a failed absorb holds none, and a read brings them in later
        val back = mutableListOf<String>()
        for ((postId, reader) in targets) {
            val events = redacted + byPost[postId.value].orEmpty()
            if (events.isNotEmpty() && reader.absorbLive(events)) back += idsByPost[postId.value].orEmpty()
        }
        lock.withLock { back.forEach(::keepRouted) }
        redactedIds.forEach { heardRedactions.emit(it) }
        back.forEach { heardActions.emit(it) }
    }

    /**
     * Actions a read of their post gave its fold, oldest first: those not kept yet are kept and heard. One kept already stays where it
     * is, or a read of a big post would push out an id another post's session just heard and hasn't looked up yet.
     */
    private suspend fun keepRead(eventIds: List<String>) {
        val fresh = lock.withLock { eventIds.filter { it !in routedActions }.onEach(::keepRouted) }
        fresh.forEach { heardActions.emit(it) }
    }

    // Under the lock; constant time
    private fun keepRouted(eventId: String) {
        routedActions.remove(eventId)
        routedActions += eventId
        if (routedActions.size > MAX_ROUTED_ACTIONS) routedActions.remove(routedActions.first())
    }

    // Under the lock; constant time
    private fun keep(eventId: String, rawEvent: String, isAction: Boolean) {
        if (eventId in typedRedactions || eventId in encryptedRedactions) return
        (if (isAction) typedRedactions else encryptedRedactions)[eventId] = rawEvent
        if (typedRedactions.size + encryptedRedactions.size > MAX_REDACTIONS) {
            val from = if (encryptedRedactions.isNotEmpty()) encryptedRedactions else typedRedactions
            from.remove(from.keys.first())
        }
    }

    companion object {
        const val ENCRYPTED_EVENT_TYPE = "m.room.encrypted"
        const val MAX_REDACTIONS = 2000
        private const val MAX_REDACTIONS_IN_FLIGHT = 64
        const val MAX_ROUTED_ACTIONS = 512
        private const val MAX_ACTIONS_IN_FLIGHT = 64

        /** With the registry's idle sessions (`SpiralPostRegistry.MAX_SESSIONS_IDLE`), 16 folds of posts no row shows, iOS's number. */
        const val MAX_IDLE_READERS = 8
    }
}
