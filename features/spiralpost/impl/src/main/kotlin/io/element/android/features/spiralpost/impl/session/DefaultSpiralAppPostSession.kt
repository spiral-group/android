/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import android.content.Context
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralAppPrivateStore
import io.element.android.features.spiralpost.api.SpiralElapsedClock
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.api.SpiralPostNotice
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.api.SpiralPostVerdict
import io.element.android.features.spiralpost.api.seconds
import io.element.android.features.spiralpost.impl.feed.DefaultSpiralPostFeed
import io.element.android.features.spiralpost.impl.feed.DefaultSpiralPostReader
import io.element.android.features.spiralpost.impl.session.SpiralPostWritesOnTheWay.Pending
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralWriteStart
import io.element.android.libraries.matrix.api.spiral.events.sendLogDescription
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeRequest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteOutcome
import io.element.android.libraries.spiral.strings.SpiralLanguage
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * One interactive post, live (W9 § 3.2, § 3.3, § 4.5; iOS `SpiralAppPostSession`).
 *
 * **Who owns what (one rule).** The post's reader is the room feed's: this session holds it from [start] to [stop] and never closes it.
 * Everything else is changed only under [lock], the post's own lock in [SpiralPostWritesOnTheWay]: the writes on their way ([pending]),
 * the `seq` they took and whom each mentioned and which moves it answered, the write bucket, and [shared]. The writes on their way are the
 * post's, not this session's: they outlive it, and a later session of the same post takes them over (its echo, settling, redaction).
 * A write takes its `seq`, joins [pending] and publishes its echo in one hold of [lock], so no two writes ever share a `seq`; the send
 * itself runs outside it.
 *
 * **What a request means, every reply's words, whom a write pushes and its summary are the SDK's (P5, P6).** A request is read by the
 * bridge first, then a write's summary and mentions are decided (`writeSummary`), it is numbered (`prepareWrite`), its action built
 * (`buildAction`), the bucket asked last, the order both apps keep; this session adds no rule of its own to any of them.
 *
 * **Which writes on the way still count is the fold's (W9 D18).** A write stays in [pending] until its own event is back in the room's
 * fold, is redacted, or never left; every echo and every new write hands all of them to the SDK (`echoState`, `prepareWrite`), which
 * says which still change the state. No `seq` comparison here: a redacted action frees its `seq`, so a write at or below the room's
 * highest can still be the one the room applies.
 *
 * **What becomes of a write whose event is back is the SDK's too (W9 `own_write`; the operator 2026-12-06, «Повтор, інакше підказка»).**
 * It is asked once per event id, as the write leaves [pending] (`settleOwnWrite`), and its answer is done as it says: landed or gone, the
 * write just leaves; resent, the SDK's write takes its place in [pending] and its content goes out as it is, outside [lock], once: a
 * resend that fails leaves as a refusal does; superseded, it leaves; refused, it leaves and the person is told
 * ([SpiralPostNotice.MoveDidNotCount]); a duplicate (a copy a resend made after the server forgot the id) is redacted quietly and
 * the write is settled by its first event. A settle the SDK can't answer leaves as landed. Every lost event is redacted the room's way,
 * once more if that fails, then given up. The writes on the way live in memory only, for the person's session.
 *
 * **A write whose event id isn't known is found by its transaction id, as Rust says (spiral.26, `settleReturnedWrite`):** after every
 * absorb, live or a read, each write on the way with no event id is asked about; once found it is known by its event and settled as
 * above. A write let go is never asked about. The app reads no `unsigned.transaction_id` of its own.
 *
 * **A write's send is bounded by the SDK from the write's start:** when a try may have reached the server, the SDK answers that it may
 * have been sent; the post is answered as for a write sent, the write stays on its way, and it is sent again later under its transaction
 * id, saying so, which the server keeps as one event, until it is settled, let go, the room is left or the post is gone
 * ([SpiralPostWritesOnTheWay.sendAgainLater]). When no try could have reached it (offline), the write is not sent: `unavailable`.
 *
 * **A write encryption refuses (`InsecureDevices`, `IdentityViolations`, `CrossVerificationRequired`) is answered `rejected` at once
 * (SDK spiral.28, the host contract on `RawSendError::MaybeSent`):** it is let go and never sent again, nothing is asked and no «didn't
 * count» is said; the room says its line instead ([DefaultSpiralPostMovesPaused]), whose «Review» opens Element's resolve sheet. The
 * person taps the move again once the room is resolved. No `write.asking` / `write.answered` is pushed: the shell keeps a write's 30 s
 * timeout without them (its `protocol.ts`), and the shell lane drops them.
 *
 * The four reads the shell asks at mount (`state.shared.read`, `state.private.read`, `members.basic.read`, `time.read`; W9 § 3.3a) answer
 * from what is held — the verdict, the private store's memory, the roster in hand, the clock — and never wait for a read already on its
 * way; only a post with no verdict yet waits for its first, up to [VERDICT_DEADLINE]. A [start] cancelled on its way leaves the session
 * startable again, and never a reader counted that nobody gives back.
 */
@AssistedInject
class DefaultSpiralAppPostSession(
    @Assisted override val postEventId: EventId,
    private val room: BaseRoom,
    private val feed: DefaultSpiralPostFeed,
    private val posts: SpiralAppPosts,
    private val bridge: SpiralPostBridge,
    private val privateStore: SpiralAppPrivateStore,
    private val movesPaused: DefaultSpiralPostMovesPaused,
    private val members: SpiralPostMembers,
    private val notices: DefaultSpiralPostNotices,
    private val clock: SystemClock,
    // The touches' clock: a write's start is on it
    private val elapsed: SpiralElapsedClock,
    timeSource: TimeSource,
    @ApplicationContext private val context: Context,
    private val onTheWay: SpiralPostWritesOnTheWay,
) : SpiralAppPostSession {
    @AssistedFactory
    fun interface Factory : SpiralAppPostSession.Factory {
        override fun create(postEventId: EventId): DefaultSpiralAppPostSession
    }

    // The post's writes on the way once this session holds it ([start]); till then one of its own that nothing else knows, so a session
    // made and never started leaves nothing behind
    @Volatile
    private var post = SpiralPostWritesOnTheWay.Post(room.roomId, postEventId)
    private val lock get() = post.lock

    // What the post's writes on the way ask of the session that shows it
    private val holder = object : SpiralPostWritesOnTheWay.Holder {
        override suspend fun backOrRedacted(eventIds: Collection<String>) = feed.backOrRedacted(eventIds)

        override suspend fun publish() = this@DefaultSpiralAppPostSession.publish()

        override fun moveDidNotCount() = this@DefaultSpiralAppPostSession.moveDidNotCount()

        override fun refused(refusal: SpiralRawSendException) = movesPaused.refused(refusal)
    }

    // One start at a time; held across the feed's acquire, which `lock` never is
    private val starting = Mutex()
    private val origin = timeSource.markNow()
    private val scope = CoroutineScope(room.roomCoroutineScope.coroutineContext + SupervisorJob(room.roomCoroutineScope.coroutineContext.job))

    private val mutableShared = MutableStateFlow<SpiralPostShared>(SpiralPostShared.NotRead)
    override val shared: StateFlow<SpiralPostShared> = mutableShared.asStateFlow()

    // Written under `lock`; read anywhere
    @Volatile
    private var reader: DefaultSpiralPostReader? = null

    @Volatile
    private var isStopped = false

    // Under `lock`
    private val pending get() = post.pending
    private val writes = posts.postWriteBucket()

    // The private corner, as iOS answers it: every write is taken, the latest is read back at once, and the account's file is written at
    // most once per PRIVATE_FLUSH (each write rewrites it), and on stop
    private val privateLock = Mutex()
    private var privateLatest: String? = null
    private var privateUnwritten = false
    private var privateFlush: Job? = null
    private var privateWrittenAt: Duration? = null

    override suspend fun start() {
        val language = SpiralLanguage.of(context)
        starting.withLock {
            if (isStopped || reader != null) return
            // Taken and stored whole, a cancel or not: a reader the feed counted is always this session's to give back
            withContext(NonCancellable) {
                // The post's writes on the way are this session's to show from now on
                post = onTheWay.hold(room.roomId, postEventId, holder)
                val held = try {
                    feed.acquire(postEventId, language)
                } catch (e: Exception) {
                    // No reader, no session showing the post: its writes on the way aren't held by one that never will
                    onTheWay.letGo(post, holder)
                    throw e
                }
                val stopped = lock.withLock {
                    // Stopped while it was taken: the feed gets it back at once
                    if (!isStopped) reader = held
                    isStopped
                }
                if (stopped) {
                    onTheWay.letGo(post, holder)
                    feed.release(postEventId)
                    return@withContext
                }
                scope.launch { held.verdict.collect { verdict -> lock.withLock { publish(catchUp = (verdict as? SpiralPostVerdict.Read)?.catchUp == true) } } }
                // An action of ours may settle a write known by its event, or one found by its transaction id
                scope.launch {
                    merge(feed.redactions, feed.actions).collect { id ->
                        lock.withLock { if (pending.any { it.eventId == id || it.eventId == null }) publish() }
                    }
                }
                // Read now, so the shell's handshake gets it from memory
                scope.launch { privateStore.read(postEventId) }
                if (held.verdict.value is SpiralPostVerdict.Read) held.readIfStale()
            }
        }
    }

    override suspend fun stop() {
        val before = post
        val first = before.lock.withLock {
            if (isStopped) return
            isStopped = true
            reader.also { reader = null }
        }
        // A start that took the post over meanwhile stores its reader under the post's lock, having read [isStopped] there: taken here
        val held = first ?: post.takeIf { it !== before }?.let { now -> now.lock.withLock { reader.also { reader = null } } }
        // Its writes on the way go on, the post's
        withContext(NonCancellable) { onTheWay.letGo(post, holder) }
        // What the post kept goes to the file before the session goes
        withContext(NonCancellable) {
            privateLock.withLock { privateFlush }?.cancel()
            flushPrivate()
        }
        scope.cancel()
        if (held != null) withContext(NonCancellable) { feed.release(postEventId) }
    }

    override fun readIfStale() {
        reader?.readIfStale()
    }

    override fun markStale() {
        reader?.markStale()
    }

    override fun personAsked() {
        reader?.personAsked()
    }

    override fun membersChanges(): Flow<String> = members.changes(room) { reader != null && !isStopped }

    override suspend fun answer(method: String, argsJson: String, instance: SpiralPostInstance): String {
        val request = bridge.request(method, argsJson, instance.granted.values)
        if (request is SpiralBridgeRequest.Refused) return request.replyJson
        if (isStopped) return bridge.failure(SpiralBridgeCode.Gone, "this app is no longer mounted")
        return when (request) {
            SpiralBridgeRequest.AppContext -> bridge.ok(
                buildJsonObject {
                    put("userId", room.sessionId.value)
                    put("roomId", room.roomId.value)
                    put("postId", postEventId.value)
                }.toString()
            )
            SpiralBridgeRequest.Members -> bridge.ok(members.payload(room).toString())
            SpiralBridgeRequest.SharedRead -> sharedRead()
            is SpiralBridgeRequest.SharedWrite -> sharedWrite(request, touched = instance.activation.isRecent())
            SpiralBridgeRequest.PrivateRead -> privateRead().fold(
                onSuccess = { bridge.ok("""{"state":$it}""") },
                onFailure = {
                    Timber.w("A post's private state couldn't be read: ${it.javaClass.simpleName}")
                    bridge.failure(SpiralBridgeCode.Unavailable, "this post's private state could not be read")
                },
            )
            is SpiralBridgeRequest.PrivateWrite -> privateWrite(request.stateJson)
            SpiralBridgeRequest.Time -> time()
            is SpiralBridgeRequest.Haptic -> SpiralPostUiAnswers.haptic(request.strength, instance, bridge)
            SpiralBridgeRequest.Expand -> SpiralPostUiAnswers.expand(instance, bridge)
            is SpiralBridgeRequest.Refused -> request.replyJson
        }
    }

    /** Seconds on a clock that never jumps, for the buckets. */
    private fun nowSeconds(): Double = origin.elapsedNow().inWholeMilliseconds / 1000.0

    /** `{now, floor}`: never earlier than the newest action known (W9 § 3.2). */
    private fun time(): String {
        val floor = (reader?.verdict?.value as? SpiralPostVerdict.Read)?.snapshot?.newestTs ?: 0L
        return bridge.time(clock.epochMillis(), floor)
    }

    private suspend fun sharedRead(): String {
        // Answered from what is held; only «not read yet» waits, for the first verdict
        val shown = mutableShared.value.takeIf { it != SpiralPostShared.NotRead }
            ?: withTimeoutOrNull(VERDICT_DEADLINE) { mutableShared.first { it != SpiralPostShared.NotRead } }
        return when (shown) {
            is SpiralPostShared.Vouched -> bridge.ok("""{"state":${shown.stateJson},"seq":${shown.seq}}""")
            SpiralPostShared.Failed, SpiralPostShared.NotRead, null -> bridge.failure(SpiralBridgeCode.Unavailable, "this post's state could not be read")
        }
    }

    private suspend fun privateRead(): Result<String> = privateLock.withLock { privateLatest }?.let { Result.success(it) }
        ?: privateStore.read(postEventId)

    /** The state as the bridge measured it, kept and read back as it is. */
    private suspend fun privateWrite(encoded: String): String {
        privateLock.withLock {
            privateLatest = encoded
            privateUnwritten = true
            if (privateFlush?.isActive != true) {
                val wait = privateWrittenAt?.let { PRIVATE_FLUSH - (origin.elapsedNow() - it) } ?: Duration.ZERO
                privateFlush = scope.launch {
                    delay(wait)
                    // A write that came while the file was written is written on the next turn
                    while (flushPrivate()) delay(PRIVATE_FLUSH)
                }
            }
        }
        return bridge.ok(null)
    }

    /**
     * Writes the latest private corner to the file if it isn't there yet; it counts as there only once the write succeeded. Whether a newer
     * one came meanwhile and waits for the next turn.
     */
    private suspend fun flushPrivate(): Boolean {
        val value = privateLock.withLock {
            if (!privateUnwritten) return false
            privateWrittenAt = origin.elapsedNow()
            privateLatest
        } ?: return false
        return privateStore.replace(postEventId, value).fold(
            onSuccess = {
                privateLock.withLock {
                    if (privateLatest === value) privateUnwritten = false
                    privateUnwritten
                }
            },
            onFailure = {
                // Kept in memory for this session, read back from there, and tried again with the next write or the stop
                Timber.w("A post's private state couldn't be kept: ${it.javaClass.simpleName}")
                false
            },
        )
    }

    /** W9 § 3.3, in its order. */
    private suspend fun sharedWrite(request: SpiralBridgeRequest.SharedWrite, touched: Boolean): String {
        // When the post asked, the write's start: the SDK bounds its send from here
        val startedAt = elapsed.seconds()
        // Before anything is numbered: nothing that waits on the network happens between the seq and the send
        // Whom the room has loaded, never waited for: the shell's 5 s from the post's request leave a second above the SDK's own 4 s
        val joined = if (request.summaryJson != null) members.loadedPeople(room).toList() else emptyList()
        val prepared = lock.withLock { prepare(request, touched, joined) }
        val ready = when (prepared) {
            is Prepared.Refused -> {
                Timber.w("A post's write was refused (${prepared.code}): ${prepared.reason}")
                return bridge.failure(prepared.code, prepared.reason)
            }
            is Prepared.Ready -> prepared
        }
        // The send's outcome is the send's, not the asker's: a request cancelled mid-flight can't know whether the room got it, so the
        // send goes on in the session's scope and only a real failure takes the echo back. A stop cancels it with the session: then it may
        // have reached the server, and it stays on its way, the post's, sent again later under its id as a write that may have been sent
        val sent = scope.async {
            val result = try {
                // Under the SDK's id: one move, one event at the server
                val start = SpiralWriteStart(startedAt = startedAt, nowSeconds = elapsed.seconds())
                room.spiral.events.sendRaw(SPIRAL_ACTION_EVENT_TYPE, ready.content, ready.onItsWay.write.transactionId, start)
            } catch (e: CancellationException) {
                Timber.i("A post's write was cut short by its session's stop; it is sent again later")
                onTheWay.sendAgainLater(post, ready.onItsWay, ready.content)
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.fold(
                // The room has it: whatever goes wrong in keeping the echo is logged, never the write's failure
                onSuccess = { eventId ->
                    runCatchingExceptions { onTheWay.landed(post, ready.onItsWay, eventId) }
                        .onFailure { Timber.w("A post's sent write couldn't be followed: ${it.javaClass.simpleName}") }
                },
                onFailure = {
                    when {
                        it is SpiralRawSendException.MaybeSent -> {
                            // It may be in the room already: kept on its way, the post's, and sent again under its id, which the server
                            // keeps as one event, whether this session lives on or not
                            Timber.i("A post's write may have been sent; it is sent again later")
                            onTheWay.sendAgainLater(post, ready.onItsWay, ready.content)
                        }
                        it.isEncryptionRefusal() -> {
                            // Never sent again: the person taps again once the room is resolved. The room says its line, every time
                            Timber.i("A post's write was refused for encryption (${it.sendLogDescription}); it isn't sent")
                            onTheWay.letGoOf(post, ready.onItsWay)
                            movesPaused.refused(it as SpiralRawSendException)
                        }
                        else -> {
                            Timber.w("A post's write couldn't be sent: ${it.sendLogDescription}")
                            onTheWay.letGoOf(post, ready.onItsWay)
                        }
                    }
                },
            )
            result
        }
        val result = try {
            sent.await()
        } catch (ignored: CancellationException) {
            // The session stopped under the send and took it with it; the asker, still there, is told so rather than left unanswered
            currentCoroutineContext().ensureActive()
            return bridge.failure(SpiralBridgeCode.Gone, "this app is no longer mounted")
        }
        // It comes back through the feed like anyone's; the echo only replays what is on its way there. A write that may have been sent
        // is answered as sent: answering `unavailable` would make the post's retry a second move
        return result.fold(
            onSuccess = { bridge.ok(null) },
            onFailure = { if (it is SpiralRawSendException.MaybeSent) bridge.ok(null) else unsent(it) },
        )
    }

    /**
     * The answer to a write that didn't go out. An encryption refusal is final, `rejected`: the post was never told this move was sent, and
     * the room's line says why, not a line about the move. Anything else is `unavailable`, for the post's own retry.
     */
    private fun unsent(cause: Throwable): String = if (cause.isEncryptionRefusal()) {
        bridge.failure(SpiralBridgeCode.Rejected, "the room's security change needs review")
    } else {
        bridge.failure(SpiralBridgeCode.Unavailable, "the action could not be sent")
    }

    /** Whether it was said: a stopped session says nothing. */
    private fun moveDidNotCount(): Boolean {
        if (isStopped) return false
        notices.tell(SpiralPostNotice.MoveDidNotCount(postEventId))
        return true
    }

    private sealed interface Prepared {
        data class Refused(val code: SpiralBridgeCode, val reason: String) : Prepared

        class Ready(val onItsWay: Pending, val content: String) : Prepared
    }

    // Under `lock`
    private suspend fun prepare(request: SpiralBridgeRequest.SharedWrite, touched: Boolean, joined: List<String>): Prepared {
        val reader = reader ?: return Prepared.Refused(SpiralBridgeCode.Unavailable, "this post is not open")
        val read = reader.verdict.value as? SpiralPostVerdict.Read
            // Writing on a state nobody vouched for would publish a change built on a hole; the person's write asks for a read now
            ?: return Prepared.Refused(SpiralBridgeCode.Unavailable, "this post's state is not ready").also { reader.personAsked() }
        dropReturned()
        val fold = reader.fold
        val onTheirWay = pending.map(Pending::write)
        // The summary before the op (posts crate P6, agreed with iOS): a write bad in both is refused for its summary in both apps
        val said = fold.writeSummary(request.summaryJson, touched = touched, joined, onTheirWay).getOrElse { return refusedBy(it) }
        val write = fold.prepareWrite(request.opJson, onTheirWay).getOrElse { return refusedBy(it) }
        val content = posts.buildAction(postEventId, request.opJson, write.seq, said.summaryJson, said.mentions).getOrElse { return refusedBy(it) }
        // Last, so only a write that goes out spends a token
        if (!writes.take(nowSeconds())) return Prepared.Refused(SpiralBridgeCode.Rejected, "too many writes")
        val onItsWay = Pending(
            SpiralPendingWrite(
                opJson = request.opJson,
                seq = write.seq,
                transactionId = write.transactionId,
                mentions = said.mentions,
                answers = said.answers,
            ),
        )
        pending += onItsWay
        val seq = maxOf(read.snapshot.highestSeq, write.seq)
        mutableShared.value = SpiralPostShared.Vouched(write.echoStateJson, seq, read.snapshot.isReady)
        // The same post shown in another timeline of the room (a thread, the pinned list) shows the move on its way too
        post.holders.forEach { if (it !== holder) it.publish() }
        return Prepared.Ready(onItsWay, content)
    }

    private fun refusedBy(cause: Throwable): Prepared.Refused = SpiralPostUiAnswers.refusal(cause).let { (code, reason) -> Prepared.Refused(code, reason) }

    /**
     * Settles the writes whose own event is back in the fold or redacted: no longer on their way, each asked about once, as it leaves
     * [pending] (or is replaced in it). Then the writes whose event id isn't known, found by their transaction id (Rust's
     * `settleReturnedWrite`). Under [lock].
     */
    private suspend fun dropReturned() {
        val sent = pending.filter { it.eventId != null }
        if (sent.isNotEmpty()) {
            val back = feed.backOrRedacted(sent.mapNotNull(Pending::eventId))
            sent.filter { it.eventId in back }.forEach { settle(it) }
        }
        // After the known ones: a duplicate's write is found here by its first event
        pending.filter { it.eventId == null }.forEach { settleReturned(it) }
    }

    /** [write], whose event id isn't known, settled by its event if Rust finds one under its transaction id; under [lock]. */
    private suspend fun settleReturned(write: Pending) {
        val fold = reader?.fold ?: return
        val others = pending.filter { it !== write }.map(Pending::write)
        val returned = fold.settleReturnedWrite(write.write, others).getOrElse {
            Timber.w("A post's write on its way couldn't be looked up by its transaction id: ${it.javaClass.simpleName}")
            null
        } ?: return
        // Known by its event from now on: not sent again, and a send still under way changes nothing when it answers
        write.eventId = returned.eventId
        apply(write, returned.outcome)
    }

    /** What the SDK says becomes of [write], whose event is back, done; under [lock]. */
    private suspend fun settle(write: Pending) {
        val eventId = write.eventId ?: return
        val others = pending.filter { it !== write }.map(Pending::write)
        val outcome = reader?.fold?.settleOwnWrite(eventId, write.write, others)?.getOrElse {
            // Back all the same: it leaves, as before the SDK answered this
            Timber.w("A post's returned write couldn't be settled: ${it.javaClass.simpleName}")
            null
        }
        if (outcome is SpiralWriteOutcome.Duplicate) {
            // A copy: no move. Redacted quietly, and the write is found again by its first event (dropReturned, next)
            onTheWay.redactLost(post, outcome.redactEventId)
            write.eventId = null
            return
        }
        apply(write, outcome)
    }

    /** [outcome], the SDK's answer for [write] whose event is back, done; under [lock]. A settle the SDK couldn't answer leaves as landed. */
    private fun apply(write: Pending, outcome: SpiralWriteOutcome?) {
        when (outcome) {
            null, SpiralWriteOutcome.Landed, SpiralWriteOutcome.Gone -> pending.remove(write)
            // A copy leaves with its redaction: the write's first event counts (its own event never is one, found by its transaction id)
            is SpiralWriteOutcome.Duplicate -> {
                pending.remove(write)
                onTheWay.redactLost(post, outcome.redactEventId)
            }
            is SpiralWriteOutcome.Resend -> {
                // The SDK's resend keeps whom the lost write mentioned, who had their push, and the moves it answered
                val again = Pending(outcome.write)
                pending[pending.indexOf(write)] = again
                // Rust's order: the lost event goes first, then the move. Neither is the post's to cancel: closing the post would drop the
                // SDK's own retries with the call, and the person would never hear their move didn't count
                onTheWay.redactThenResend(post, again, outcome.redactEventId, outcome.contentJson)
            }
            is SpiralWriteOutcome.Superseded -> {
                pending.remove(write)
                onTheWay.redactLost(post, outcome.redactEventId)
            }
            is SpiralWriteOutcome.Refused -> {
                Timber.i("A post's lost write wasn't sent again: ${outcome.reason}")
                pending.remove(write)
                moveDidNotCount()
                onTheWay.redactLost(post, outcome.redactEventId)
            }
        }
    }

    /**
     * The room's fold with [pending] replayed, as the fold says they apply; under [lock]. [catchUp] when the reader's verdict came from a
     * re-read that recovered history; a take-back is this phone's own, and live.
     */
    private suspend fun publish(catchUp: Boolean = false) {
        val verdict = reader?.verdict?.value ?: return
        mutableShared.value = when (verdict) {
            SpiralPostVerdict.NotRead -> SpiralPostShared.NotRead
            SpiralPostVerdict.Failed -> SpiralPostShared.Failed
            is SpiralPostVerdict.Read -> {
                val snapshot = verdict.snapshot
                dropReturned()
                val confirmed = SpiralPostShared.Vouched(snapshot.stateJson, snapshot.highestSeq, snapshot.isReady, catchUp = catchUp)
                if (pending.isEmpty()) {
                    confirmed
                } else {
                    val echo = reader?.fold?.echoState(pending.map(Pending::write))?.getOrNull()
                    if (echo == null) {
                        Timber.w("A post's echo couldn't be folded; showing the confirmed state")
                        confirmed
                    } else {
                        SpiralPostShared.Vouched(echo, maxOf(snapshot.highestSeq, pending.maxOf(Pending::seq)), snapshot.isReady, catchUp = catchUp)
                    }
                }
            }
        }
    }

    companion object {
        // W9 § 3.2 says 8 s (iOS); the shell answers `unavailable` itself after 5 s, so waiting longer holds a request nobody waits for
        val VERDICT_DEADLINE = 5.seconds
        val PRIVATE_FLUSH = 300.milliseconds
    }
}

@BindingContainer
@ContributesTo(RoomScope::class)
interface SpiralAppPostSessionBindingContainer {
    @Binds
    fun bindSessionFactory(factory: DefaultSpiralAppPostSession.Factory): SpiralAppPostSession.Factory
}
