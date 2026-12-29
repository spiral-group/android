/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostActivation
import io.element.android.features.spiralpost.api.SpiralPostNotice
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.impl.feed.DefaultSpiralPostFeed
import io.element.android.features.spiralpost.test.FakeSpiralAppPrivateStore
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.FakeSpiralPostInstance
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ProgressCallback
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaFile
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventOrigin
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralObservedEvent
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.events.SpiralWriteStart
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostReader
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPreparedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRedaction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralResendRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReturnedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralTokenBucket
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteOutcome
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteSummary
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPostReader
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPosts
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostBridge
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostTouches
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSnapshot
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** W9 § 3.2, § 3.3, § 3.3a, § 3.5 and § 11 (2): one post's session over a fold, a feed and a room that answer what each test scripts. */
@RunWith(AndroidJUnit4::class)
class DefaultSpiralAppPostSessionTest {
    private val post = EventId("\$post")
    private val me = "@me:server.org"
    private val bob = "@bob:server.org"
    private val carol = "@carol:server.org"

    /**
     * The fold: [snapshot] is the room's; a write numbers itself as the crate does and echoes how many operations it replays. As the
     * crate, a write on its way counts while no known action holds its `seq`: one past the room's highest, or one on a `seq` a redaction
     * [freed]. With none counted, the echo is the room's state.
     */
    private inner class Harness(val scope: TestScope) {
        var snapshot: SpiralAppPostSnapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1)
        var refusal: SpiralWriteRefusal? = null

        /**
         * What the SDK's write summary answers, as a test scripts it. By default a stand-in, not the rule: the summary as written, naming
         * the joined people it notifies other than oneself. The rule is the crate's, run on a device by post-touches-vectors.json.
         */
        var summarize: (String?, Boolean, List<String>, List<SpiralPendingWrite>) -> Result<SpiralWriteSummary> = { summary, _, joined, _ ->
            val named = summary
                ?.let { Json.parseToJsonElement(it).jsonObject["notify_users"]?.jsonArray?.map { user -> user.jsonPrimitive.content } }
                .orEmpty()
                .filter { it in joined && it != me }
                .distinct()
            Result.success(SpiralWriteSummary(summary, named, emptyList()))
        }
        var actionRefusal: SpiralWriteRefusal? = null
        val built = mutableListOf<Built>()
        val sent = mutableListOf<String>()

        /** The transaction id each send went under, in the order of [sent]. */
        val transactionIds = mutableListOf<String?>()

        /** The start each send was given, in the order of [sent]. */
        val starts = mutableListOf<SpiralWriteStart?>()

        /** Whether each send said an earlier one may have been sent, in the order of [sent]. */
        val mayHaveSent = mutableListOf<Boolean>()
        var send: suspend (String) -> Result<EventId> = { Result.success(EventId("\$sent${sent.size}")) }
        var read: suspend () -> Result<SpiralEventWithRelations> = { Result.success(SpiralEventWithRelations("post", emptyList())) }
        var reads = 0
        var memberUpdates = 0
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val clock = FakeSystemClock(epochMillisResult = 1_000_000)

        /** The touches' clock: a write's start and the refusal asks. */
        val elapsed = FakeSpiralElapsedClock()
        val privateStore = FakeSpiralAppPrivateStore()
        var thumbnail: suspend (MediaSource) -> Result<ByteArray> = { Result.success(byteArrayOf(1, 2, 3)) }
        var thumbnailLoads = 0

        /** What the room's feed reads as a redaction: none unless a test says so. */
        var redactionOf: (String) -> SpiralRedaction? = { null }

        /** The `seq`s at or below the room's highest that no known action holds: their action was redacted. */
        var freed = setOf<Long>()

        /** Every set of writes on their way the session handed the fold, oldest first. */
        val handed = mutableListOf<List<SpiralPendingWrite>>()

        private fun counted(pending: List<SpiralPendingWrite>) = pending.count { it.seq > snapshot.highestSeq || it.seq in freed }

        /** When set, making a reader waits for it: an acquire on its way. */
        var making: CompletableDeferred<Unit>? = null
        val otherFolds = mutableMapOf<EventId, FakeSpiralAppPostReader>()

        /** What the SDK says of our write whose event is back: landed, unless a test says otherwise. */
        var settle: (String, SpiralPendingWrite, List<SpiralPendingWrite>) -> Result<SpiralWriteOutcome> =
            { _, _, _ -> Result.success(SpiralWriteOutcome.Landed) }

        /** Our own actions the fold holds, by the transaction id the server handed back with each: the first under each id. */
        val ownBack = mutableMapOf<String, String>()

        /**
         * What the SDK says of our write found by its transaction id, as the crate does: none until an action under it is held; then its
         * first event, with [settle]'s answer for it.
         */
        var settleReturned: (SpiralPendingWrite, List<SpiralPendingWrite>) -> Result<SpiralReturnedWrite?> = { write, pending ->
            runCatchingExceptions {
                ownBack[write.transactionId]?.let { eventId -> SpiralReturnedWrite(eventId, settle(eventId, write, pending).getOrThrow()) }
            }
        }

        /** Every redaction asked of the room, failed ones too, and what it answers. */
        val redactions = mutableListOf<EventId>()

        /** Each redaction with how many sends had gone out before it. */
        val redactedBeforeSend = mutableListOf<Pair<EventId, Int>>()
        var redactResult: (EventId) -> Result<Unit> = { Result.success(Unit) }

        /** What a redaction waits for before it answers. */
        var redactWait: suspend () -> Unit = {}

        /** The redactions that answered, after [redactWait]: one cancelled on its way isn't here. */
        val redactionsDone = mutableListOf<EventId>()

        /** What the roster's load waits for before it lands. */
        var rosterWait: suspend () -> Unit = {}

        val notices = DefaultSpiralPostNotices()
        val told = mutableListOf<SpiralPostNotice>()

        val fold = FakeSpiralAppPostReader(
            settleOwnWriteResult = { eventId, write, pending -> settle(eventId, write, pending) },
            settleReturnedWriteResult = { write, pending -> settleReturned(write, pending) },
            snapshotResult = { Result.success(snapshot) },
            writeSummaryResult = { summary, touched, joined, pending -> summarize(summary, touched, joined, pending) },
            prepareWriteResult = { _, pending ->
                handed += pending
                refusal?.let { Result.failure(SpiralWriteRefusedException(it)) }
                    ?: (maxOf(snapshot.highestSeq, pending.maxOfOrNull { it.seq } ?: 0) + 1).let { seq ->
                        Result.success(SpiralPreparedWrite("""{"ops":${counted(pending) + 1}}""", seq, transactionId = "spiral-write-$seq"))
                    }
            },
            echoStateResult = { pending ->
                handed += pending
                Result.success(counted(pending).takeIf { it > 0 }?.let { """{"ops":$it}""" } ?: snapshot.stateJson)
            },
        )

        /** The post's room: its scope ends when the room closes. */
        val roomScope = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext.job))

        val room = FakeBaseRoom(
            sessionId = io.element.android.libraries.matrix.api.core.SessionId(me),
            roomCoroutineScope = roomScope,
            spiral = FakeSpiralRoom(events = Events()),
            updateMembersResult = { memberUpdates++ },
        ).apply {
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)), aRoomMember(UserId(bob)), aRoomMember(UserId(carol)))))
        }

        private inner class Events : SpiralRoomEvents by FakeSpiralRoomEvents() {
            override suspend fun sendRaw(
                eventType: String,
                contentJson: String,
                transactionId: String?,
                start: SpiralWriteStart?,
                mayHaveSent: Boolean,
            ): Result<EventId> {
                assertThat(eventType).isEqualTo(SPIRAL_ACTION_EVENT_TYPE)
                sent += contentJson
                transactionIds += transactionId
                starts += start
                this@Harness.mayHaveSent += mayHaveSent
                return send(contentJson)
            }

            override suspend fun ignoreDeviceTrust(devices: Map<UserId, List<DeviceId>>): Result<Unit> = Result.success(Unit)

            override suspend fun loadOrFetchEventWithRelations(eventId: EventId, relationType: SpiralRelationType?): Result<SpiralEventWithRelations> {
                reads++
                return read()
            }

            override fun observe(eventTypes: Set<String>): Flow<List<SpiralObservedEvent>> = live

            override suspend fun redactLostMove(eventId: EventId): Result<Unit> {
                // The resend's: the redaction goes before the send
                redactedBeforeSend += eventId to sent.size
                redactions += eventId
                redactWait()
                return redactResult(eventId).also { redactionsDone += eventId }
            }
        }

        /** The crate's write bucket, as a test sets it, and the times it was asked at. */
        var bucketAllows = true
        val bucketAsked = mutableListOf<Double>()

        private val fakePosts = FakeSpiralAppPosts(
            postWriteBucketResult = {
                SpiralTokenBucket { at ->
                    bucketAsked += at
                    bucketAllows
                }
            },
            redactionResult = { Result.success(redactionOf(it)) },
            actionPostIdResult = { Result.success(post.value) },
            buildActionResult = { _, op, seq, summary, mentions ->
                actionRefusal?.let { Result.failure(SpiralWriteRefusedException(it)) } ?: run {
                    built += Built(op, seq, summary, mentions)
                    Result.success("action $seq")
                }
            },
        )

        private val posts = object : SpiralAppPosts by fakePosts {
            override suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader {
                making?.await()
                return if (postEventId == post) fold else FakeSpiralAppPostReader().also { otherFolds[postEventId] = it }
            }
        }

        private val loader = object : MatrixMediaLoader {
            override suspend fun loadMediaContent(source: MediaSource, progressCallback: ProgressCallback?) = error("not here")
            override suspend fun loadMediaThumbnail(source: MediaSource, width: Long, height: Long): Result<ByteArray> {
                thumbnailLoads++
                return thumbnail(source)
            }
            override suspend fun downloadMediaFile(
                source: MediaSource,
                mimeType: String?,
                filename: String?,
                useCache: Boolean,
                progressCallback: ProgressCallback?,
            ): Result<MediaFile> =
                error("not here")
        }

        /** The room handle a resend takes from the client, the same room's events: closed when its resend is done. */
        val own = FakeBaseRoom(roomId = room.roomId, roomCoroutineScope = scope.backgroundScope, spiral = FakeSpiralRoom(events = Events()))
        val client = FakeMatrixClient().apply { givenGetRoomResult(room.roomId, own) }

        /** The room's line about refused moves, and every refusal it was told, in order. */
        val movesPaused = DefaultSpiralPostMovesPaused(room)
        val lines = mutableListOf<SpiralRawSendException>()

        /** The post's room as the session sees it: the same room, its roster's load waiting on [rosterWait]. */
        private val sessionRoom = object : BaseRoom by room {
            override suspend fun updateMembers() {
                rosterWait()
                room.updateMembers()
            }
        }

        /** When set, the client can't look the room up: it throws, as on a store blip. */
        var getRoomFails = false

        /** How many times the writes on their way looked the room up. */
        var getRoomCalls = 0

        /** The client the writes on their way look the room up with. */
        private val ownClient = object : MatrixClient by client {
            override suspend fun getRoom(roomId: RoomId): BaseRoom? {
                getRoomCalls++
                return if (getRoomFails) error("a store blip") else client.getRoom(roomId)
            }
        }

        /** The post's writes on their way, for the person's session: they outlive any one live session of the post. */
        val writes = SpiralPostWritesOnTheWay(ownClient, scope.backgroundScope)

        val feed = DefaultSpiralPostFeed(room, posts, scope.testCoroutineDispatchers(useUnconfinedTestDispatcher = true), scope.testTimeSource)

        val session = newSession()

        /** A live session of the post, as the room makes one each time the post is shown again. */
        fun newSession() = DefaultSpiralAppPostSession(
            postEventId = post,
            room = sessionRoom,
            feed = feed,
            posts = posts,
            privateStore = privateStore,
            movesPaused = movesPaused,
            members = SpiralPostMembers(loader, scope.testTimeSource),
            clock = clock,
            elapsed = elapsed,
            timeSource = scope.testTimeSource,
            context = ApplicationProvider.getApplicationContext<Context>(),
            notices = notices,
            onTheWay = writes,
            bridge = FakeSpiralPostBridge(),
        )

        init {
            scope.backgroundScope.launch { notices.notices.collect { told += it } }
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { movesPaused.refusals.collect { lines += it } }
        }

        /** Live actions of the post, someone else's unless [ids] names ours: the fold now says [next]. */
        suspend fun hear(next: SpiralAppPostSnapshot, ids: List<String> = listOf("\$a${next.highestSeq}")) {
            snapshot = next
            live.emit(ids.map { SpiralObservedEvent(EventId(it), SPIRAL_ACTION_EVENT_TYPE, "{}", 0, SpiralEventOrigin.SYNC, false) })
        }

        /** Our own action back as [id], with the transaction id the server hands back to the device that sent it: the fold now says [next]. */
        suspend fun hearOwn(next: SpiralAppPostSnapshot, id: String, transactionId: String) {
            snapshot = next
            ownBack.putIfAbsent(transactionId, id)
            val json = """{"type":"$SPIRAL_ACTION_EVENT_TYPE","sender":"$me","unsigned":{"transaction_id":"$transactionId"}}"""
            live.emit(listOf(SpiralObservedEvent(EventId(id), SPIRAL_ACTION_EVENT_TYPE, json, 0, SpiralEventOrigin.SYNC, false)))
        }
    }

    private data class Built(val op: String, val seq: Long, val summary: String?, val mentions: List<String>)

    private fun TestScope.started(configure: Harness.() -> Unit = {}): Harness = Harness(this).apply(configure).also {
        backgroundScope.async { it.session.start() }
        runCurrent()
    }

    private val touched = FakeSpiralPostInstance(activation = SpiralPostActivation({ 0L }, FakeSpiralPostTouches(isRecentResult = { true })))
    private val untouched = FakeSpiralPostInstance()

    private fun reply(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject
    private fun JsonObject.ok() = this["ok"]!!.jsonPrimitive.boolean
    private fun JsonObject.code() = this["code"]?.jsonPrimitive?.content

    private suspend fun Harness.write(
        op: String = """{"set":{"path":["x"],"value":1}}""",
        summary: String? = null,
        from: FakeSpiralPostInstance = touched,
        to: DefaultSpiralAppPostSession = session,
    ) = reply(to.answer("state.shared.write", """{"op":$op${summary?.let { ""","summary":$it""" }.orEmpty()}}""", from))

    // ---- reads, and the shell's handshake (W9 § 3.3a)

    @Test
    fun `state shared read answers the vouched state and seq`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"a":[1,2]}""", knownCount = 4) }
        val answer = h.session.answer("state.shared.read", "null", touched)
        assertThat(answer).isEqualTo("""{"ok":true,"data":{"state":{"a":[1,2]},"seq":4}}""")
    }

    @Test
    fun `a post not read yet is waited for, up to 8 s, then unavailable, never an empty state`() = runTest {
        val gate = CompletableDeferred<Result<SpiralEventWithRelations>>()
        val h = started { read = { gate.await() } }
        val answer = backgroundScope.async { h.session.answer("state.shared.read", "null", touched) }
        advanceTimeBy(DefaultSpiralAppPostSession.VERDICT_DEADLINE.inWholeMilliseconds - 1)
        assertThat(answer.isCompleted).isFalse()
        advanceTimeBy(2)
        assertThat(reply(answer.await()).code()).isEqualTo("unavailable")
    }

    @Test
    fun `a failed read is unavailable at once`() = runTest {
        val h = started { read = { Result.failure(IllegalStateException("offline")) } }
        assertThat(reply(h.session.answer("state.shared.read", "null", touched)).code()).isEqualTo("unavailable")
    }

    @Test
    fun `the handshake's four reads answer from what is held while a read is on its way`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"b":2}""", knownCount = 2, newestTs = 2_000_000) }
        h.privateStore.states[post] = """{"seal":"x"}"""
        // A second read that never ends
        h.read = { awaitCancellation() }
        h.session.markStale()
        h.session.readIfStale()
        runCurrent()
        assertThat(h.reads).isEqualTo(2)
        val answers = listOf("state.shared.read", "state.private.read", "members.basic.read", "time.read").map { method ->
            backgroundScope.async { h.session.answer(method, "null", touched) }
        }
        runCurrent()
        assertThat(answers.all { it.isCompleted }).isTrue()
        assertThat(answers[0].await()).isEqualTo("""{"ok":true,"data":{"state":{"b":2},"seq":2}}""")
        assertThat(answers[1].await()).isEqualTo("""{"ok":true,"data":{"state":{"seal":"x"}}}""")
        assertThat(reply(answers[2].await())["data"]!!.jsonObject["members"]!!.jsonArray).hasSize(3)
        assertThat(reply(answers[3].await())["data"]!!.jsonObject["floor"]!!.jsonPrimitive.long).isEqualTo(2_000_000)
        // The roster in hand: not loaded again
        assertThat(h.memberUpdates).isEqualTo(0)
    }

    @Test
    fun `time is never earlier than the newest action known`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(knownCount = 1, newestTs = 5_000_000) }
        val behind = reply(h.session.answer("time.read", "null", touched))["data"]!!.jsonObject
        assertThat(behind["now"]!!.jsonPrimitive.long).isEqualTo(5_000_000)
        h.clock.epochMillisResult = 6_000_000
        val ahead = reply(h.session.answer("time.read", "null", touched))["data"]!!.jsonObject
        assertThat(ahead["now"]!!.jsonPrimitive.long).isEqualTo(6_000_000)
        assertThat(ahead["floor"]!!.jsonPrimitive.long).isEqualTo(5_000_000)
    }

    @Test
    fun `the context names the viewer, the room and the post`() = runTest {
        val h = started()
        val data = reply(h.session.answer("app.context.read", "null", touched))["data"]!!.jsonObject
        assertThat(data["userId"]!!.jsonPrimitive.content).isEqualTo(me)
        assertThat(data["roomId"]!!.jsonPrimitive.content).isEqualTo(h.room.roomId.value)
        assertThat(data["postId"]!!.jsonPrimitive.content).isEqualTo(post.value)
    }

    // ---- a shared write, in order (W9 § 3.3)

    @Test
    fun `a write before any read succeeded is unavailable, and nothing is sent`() = runTest {
        val h = started { read = { Result.failure(IllegalStateException("offline")) } }
        assertThat(h.write().code()).isEqualTo("unavailable")
        assertThat(h.sent).isEmpty()
    }

    @Test
    fun `a burst numbers itself, and the echo shows the writes on their way until the room has them`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 3) }
        val gate = CompletableDeferred<Unit>()
        h.send = {
            gate.await()
            Result.success(EventId("\$x"))
        }
        val writes = (1..3).map { backgroundScope.async { h.write() } }
        runCurrent()
        assertThat(h.built.map { it.seq }).containsExactly(4L, 5L, 6L).inOrder()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":3}""", 6, true))
        gate.complete(Unit)
        runCurrent()
        assertThat(writes.map { it.await().ok() }).containsExactly(true, true, true)
        // Two come back: the third is still replayed
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":5}""", knownCount = 5))
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 6, true))
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":6}""", knownCount = 6))
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":6}""", 6, true))
    }

    @Test
    fun `a send that fails takes its echo back and its seq is used again`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.send = { Result.failure(IllegalStateException("offline")) }
        assertThat(h.write().code()).isEqualTo("unavailable")
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
        h.send = { Result.success(EventId("\$x")) }
        assertThat(h.write().ok()).isTrue()
        assertThat(h.built.map { it.seq }).containsExactly(2L, 2L)
    }

    // Hardening (I3c review): the asker gone mid-flight can't know whether the room got the write; the send decides
    @Test
    fun `a write whose request is cancelled mid-flight still goes out, and keeps its echo until the room has it`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        val gate = CompletableDeferred<Unit>()
        var landed = false
        h.send = {
            gate.await()
            landed = true
            Result.success(EventId("\$x"))
        }
        val echo = SpiralPostShared.Vouched("""{"ops":1}""", 2, true)
        val asker = backgroundScope.async { h.write() }
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(echo)
        asker.cancel()
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(echo)
        gate.complete(Unit)
        runCurrent()
        assertThat(landed).isTrue()
        assertThat(h.session.shared.value).isEqualTo(echo)
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":2}""", knownCount = 2))
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":2}""", 2, true))
    }

    @Test
    fun `a write whose session stops mid-send is answered gone, not left unanswered`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.send = { awaitCancellation() }
        val asker = backgroundScope.async { h.write() }
        runCurrent()
        h.session.stop()
        runCurrent()
        assertThat(asker.await().code()).isEqualTo("gone")
    }

    @Test
    fun `a write cancelled mid-flight whose send then fails takes its echo back`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        val gate = CompletableDeferred<Unit>()
        h.send = {
            gate.await()
            Result.failure(IllegalStateException("offline"))
        }
        val asker = backgroundScope.async { h.write() }
        runCurrent()
        asker.cancel()
        gate.complete(Unit)
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    // Hardening (I3c review): a redacted action is never numbered, so the room's highest seq never takes our redacted write's echo back
    @Test
    fun `our own write redacted before the room numbered it stops being replayed`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.redactionOf = { json -> SpiralRedaction("\$mine", isAction = true).takeIf { json == "redacted" } }
        h.send = { Result.success(EventId("\$mine")) }
        assertThat(h.write().ok()).isTrue()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        h.live.emit(listOf(SpiralObservedEvent(EventId("\$mine"), SPIRAL_ACTION_EVENT_TYPE, "redacted", 0, SpiralEventOrigin.SYNC, false)))
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `our own write redacted before its send returned is never replayed after`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.redactionOf = { json -> SpiralRedaction("\$mine", isAction = true).takeIf { json == "redacted" } }
        h.send = {
            h.live.emit(listOf(SpiralObservedEvent(EventId("\$mine"), SPIRAL_ACTION_EVENT_TYPE, "redacted", 0, SpiralEventOrigin.SYNC, false)))
            Result.success(EventId("\$mine"))
        }
        assertThat(h.write().ok()).isTrue()
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    // W9 D18: a redacted action spends no seq, so the fold, not a seq comparison, says which writes on their way still count
    @Test
    fun `a write on its way at or below the room's highest seq, after a redaction freed it, is still echoed`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":3}""", knownCount = 3) }
        assertThat(h.write().ok()).isTrue()
        assertThat(h.built.single().seq).isEqualTo(4L)
        // Someone else's action took seq 4 and was redacted: the room's highest is 4, and 4 is free again
        h.freed = setOf(4L)
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":3}""", knownCount = 4))
        runCurrent()
        assertThat(h.handed.last()).containsExactly(SpiralPendingWrite("""{"set":{"path":["x"],"value":1}}""", 4, "spiral-write-4"))
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 4, true))
    }

    @Test
    fun `a write stays on its way until its own event is back, whatever the room's highest seq`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        assertThat(h.write().ok()).isTrue()
        // Others' actions pass it: the fold still gets it, and says it no longer changes the echo
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":3}""", knownCount = 3))
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":3}""", 3, true))
        h.write()
        assertThat(h.handed.last().map { it.seq }).containsExactly(2L)
        // Its own event comes back: it leaves; the second is still on its way
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":4}""", knownCount = 4), listOf("\$sent1"))
        runCurrent()
        h.write()
        assertThat(h.handed.last().map { it.seq }).containsExactly(4L)
    }

    @Test
    fun `our own write heard back before its send returned leaves at once`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.send = {
            // The room's fold takes it without a new snapshot, before the send says which event it is
            h.hear(h.snapshot, listOf("\$mine"))
            while (h.feed.backOrRedacted(listOf("\$mine")).isEmpty()) yield()
            // Everything the feed told the session about it, done
            repeat(10) { yield() }
            Result.success(EventId("\$mine"))
        }
        assertThat(h.write().ok()).isTrue()
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `our own write heard back without changing the room's snapshot stops being replayed`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        // A live move first, so the verdict is a live one
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":2}""", knownCount = 2))
        runCurrent()
        assertThat(h.write().ok()).isTrue()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 3, true))
        // No new verdict comes of it: only the event's id says it is back
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":2}""", 2, true))
    }

    @Test
    fun `our own write back only through a read, not the live feed, leaves, and the next write no longer hands it on its way`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(knownCount = 1) }
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        assertThat(h.built.last().mentions).containsExactly(bob)
        // Backgrounded, a limited sync: our move and Bob's answer reach the fold only through a read
        h.read = {
            Result.success(SpiralEventWithRelations("post", listOf(relation("\$bobMoved", 3), relation("\$sent1", 2))))
        }
        h.snapshot = aSpiralAppPostSnapshot(knownCount = 3)
        h.session.markStale()
        h.session.readIfStale()
        runCurrent()
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        // Back through the read: our ping is no longer on its way, so the crate decides on the room alone, Bob's answer in it
        assertThat(h.fold.summaries.last().pending).isEmpty()
    }

    private fun relation(eventId: String, ts: Long) =
        """{"type":"$SPIRAL_ACTION_EVENT_TYPE","event_id":"$eventId","origin_server_ts":$ts,"content":{}}"""

    // ---- a lost write (W9 § 3.5a): what the SDK says of our write whose event is back

    @Test
    fun `a lost write is redacted first, then sent again with the SDK's content as is, under its id, in its place on the way`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        val resent = SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true)
        h.losesFirstWrite(resent)
        val gate = CompletableDeferred<Unit>()
        h.send = {
            if (h.sent.size == 2) gate.await()
            Result.success(EventId("\$sent${h.sent.size}"))
        }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        // Rust's order: the lost event goes before the resend, as a lost move
        assertThat(h.redactedBeforeSend).containsExactly(EventId("\$sent1") to 1)
        // Rust's content, not one the app built, under Rust's id
        assertThat(h.sent.last()).isEqualTo("""{"resent":"as built"}""")
        assertThat(h.transactionIds.last()).isEqualTo("spiral-resend-1")
        assertThat(h.built).hasSize(1)
        // In the lost one's place: the echo replays the resend
        assertThat(h.handed.last()).containsExactly(resent)
        gate.complete(Unit)
        runCurrent()
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        assertThat(h.told).isEmpty()
        // Its own room handle, closed once the resend is done
        h.own.assertDestroyed()
    }

    @Test
    fun `a resent write keeps whom it pinged and what it answered for the writes after it`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        val resent = SpiralPendingWrite(
            opJson = """{"set":{"path":["x"],"value":1}}""",
            seq = 5,
            transactionId = "spiral-resend-1",
            isResend = true,
            mentions = listOf(carol),
            answers = listOf("\$bobMoved"),
        )
        h.losesFirstWrite(resent)
        val gate = CompletableDeferred<Unit>()
        // The resend stays on its way while the next write is made
        h.send = {
            if (h.sent.size == 2) gate.await()
            Result.success(EventId("\$sent${h.sent.size}"))
        }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        h.write(summary = "{}", from = untouched)
        val onItsWay = h.fold.summaries.last().pending.single()
        assertThat(onItsWay.mentions).containsExactly(carol)
        assertThat(onItsWay.answers).containsExactly("\$bobMoved")
        assertThat(h.handed.last().single()).isEqualTo(resent)
        gate.complete(Unit)
        runCurrent()
    }

    @Test
    fun `a resend outlives its post, stopped and its room closed, and the lost event is still redacted and the move sent`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.losesFirstWrite(SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true))
        val redacting = CompletableDeferred<Unit>()
        h.redactWait = { redacting.await() }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        // The person closes the post while the lost event is being redacted: the session stops, the room's scope ends
        h.session.stop()
        h.roomScope.cancel()
        runCurrent()
        redacting.complete(Unit)
        runCurrent()
        assertThat(h.sent.last()).isEqualTo("""{"resent":"as built"}""")
        assertThat(h.transactionIds.last()).isEqualTo("spiral-resend-1")
        assertThat(h.told).isEmpty()
        h.own.assertDestroyed()
    }

    @Test
    fun `a resend whose room the client no longer knows is the move that didn't count, told once`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.losesFirstWrite(SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true))
        h.client.givenGetRoomResult(h.room.roomId, null)
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `a resend after the person left the room sends neither the redaction nor the move, and the move didn't count`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.losesFirstWrite(SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true))
        h.own.givenRoomInfo(aRoomInfo(currentUserMembership = CurrentUserMembership.LEFT))
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.redactions).isEmpty()
        assertThat(h.sent).hasSize(1)
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        h.own.assertDestroyed()
    }

    @Test
    fun `a lost write's redaction is not sent into a room the person left`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { _, _, _ -> Result.success(SpiralWriteOutcome.Superseded(redactEventId = "\$sent1")) }
        h.own.givenRoomInfo(aRoomInfo(currentUserMembership = CurrentUserMembership.LEFT))
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.redactions).isEmpty()
        h.own.assertDestroyed()
    }

    // ---- a write encryption refuses (SDK spiral.28, the host contract on `RawSendError::MaybeSent`): rejected, never sent again, the room's line

    private val bobsDevices = SpiralRawSendException.InsecureDevices(mapOf(UserId(bob) to listOf(DeviceId("NEW"))))
    private val encryptionRefusals = listOf(
        bobsDevices,
        SpiralRawSendException.IdentityViolations(listOf(UserId(bob))),
        SpiralRawSendException.CrossVerificationRequired(),
    )

    @Test
    fun `an encryption refusal answers rejected at once, sends nothing again, says no move line, and the room says its line`() = runTest {
        for (refusal in encryptionRefusals) {
            val h = started()
            h.send = { Result.failure(refusal) }

            assertThat(h.write().code()).isEqualTo("rejected")
            advanceTimeBy(10.minutes)
            runCurrent()

            assertThat(h.sent).hasSize(1)
            assertThat(h.lines).containsExactly(refusal)
            assertThat(h.told).isEmpty()
            // Let go: no echo, nothing on its way
            assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
            assertThat(h.writes.of(h.room.roomId, post).pending).isEmpty()
            h.session.stop()
        }
    }

    @Test
    fun `a refused write's answer to the post's page names no user, no device and no exception, only a fixed reason`() = runTest {
        for (refusal in encryptionRefusals) {
            val h = started()
            h.send = { Result.failure(refusal) }

            val answer = h.session.answer("state.shared.write", """{"op":{"set":{"path":["x"],"value":1}}}""", touched)

            assertThat(reply(answer).code()).isEqualTo("rejected")
            assertThat(answer).contains("the room's security change needs review")
            assertThat(answer).doesNotContain("@")
            assertThat(answer).doesNotContain("NEW")
            assertThat(answer).doesNotContain(refusal.javaClass.simpleName)
            h.session.stop()
        }
    }

    @Test
    fun `every refused move says the room's line again, the newer refusal with it, and a tap after review goes through, none sent again`() = runTest {
        val h = started()
        val carols = SpiralRawSendException.IdentityViolations(listOf(UserId(carol)))
        h.send = { Result.failure(if (h.sent.size == 1) bobsDevices else carols) }

        assertThat(h.write().code()).isEqualTo("rejected")
        assertThat(h.write(op = """{"set":{"path":["y"],"value":1}}""").code()).isEqualTo("rejected")
        // The room resolved through «Review»: the person taps again
        h.send = { Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write(op = """{"set":{"path":["z"],"value":1}}""").ok()).isTrue()

        assertThat(h.lines).containsExactly(bobsDevices, carols).inOrder()
        // Each refused move let go its seq: each tap is sent once, none again
        assertThat(h.sent).hasSize(3)
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a write that may have been sent and is then refused stops, says no move line, and the room says its line`() = runTest {
        val h = started()
        h.send = { Result.failure(if (h.sent.size == 1) SpiralRawSendException.MaybeSent() else bobsDevices) }
        assertThat(h.write().ok()).isTrue()

        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        advanceTimeBy(10.minutes)
        runCurrent()

        // Sent twice under one id, then never again
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2").inOrder()
        assertThat(h.mayHaveSent).containsExactly(false, true).inOrder()
        // Nothing said of the move, the room's line as for any refusal (host contract step 6); the post shows the room's state, which counts
        // its event if it landed
        assertThat(h.told).isEmpty()
        assertThat(h.lines).containsExactly(bobsDevices)
        assertThat(h.writes.of(h.room.roomId, post).pending).isEmpty()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `a write that may have been sent is answered as sent, kept on its way, sent again under its id, and lands once`() = runTest {
        val h = started()
        h.send = { if (h.sent.size == 1) Result.failure(SpiralRawSendException.MaybeSent()) else Result.success(EventId("\$landed")) }
        assertThat(h.write().ok()).isTrue()
        // Kept: its echo still shows while it is sent again
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        assertThat(h.sent).hasSize(1)
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2").inOrder()
        // No shell waits on the resend: no start, so the SDK bounds it from its own
        assertThat(h.starts[1]).isNull()
        assertThat(h.told).isEmpty()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
    }

    @Test
    fun `a lost answer, then an offline resend, stays maybe sent and is never taken back`() = runTest {
        val h = started()
        // Rust's answers: the first send's answer was lost; offline, a send no try could have delivered is not sent, unless an earlier
        // one may have been, which only the app knows to say
        h.send = {
            when {
                h.sent.size == 1 -> Result.failure(SpiralRawSendException.MaybeSent())
                h.mayHaveSent.last() -> Result.failure(SpiralRawSendException.MaybeSent())
                else -> Result.failure(SpiralRawSendException.Other("the write's bound passed before any try could connect"))
            }
        }
        assertThat(h.write().ok()).isTrue()
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        // The wait doubles, and each resend says the write may have been sent
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT * 2 - 1.milliseconds)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertThat(h.sent).hasSize(3)
        assertThat(h.mayHaveSent).containsExactly(false, true, true).inOrder()
        assertThat(h.transactionIds.toSet()).containsExactly("spiral-write-2")
        advanceTimeBy(10.minutes)
        runCurrent()
        // Still on its way, its echo shown, nothing said
        assertThat(h.mayHaveSent.drop(1).all { it }).isTrue()
        assertThat(h.told).isEmpty()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        assertThat(h.writes.of(h.room.roomId, post).pending).hasSize(1)
    }

    @Test
    fun `a write that may have been sent outlives its session, and a new session of the post shows its echo and doesn't send it twice`() = runTest {
        val h = started()
        h.send = { if (h.sent.size == 1) Result.failure(SpiralRawSendException.MaybeSent()) else Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write().ok()).isTrue()
        // The person scrolls away or leaves the room: the post's session stops, and never starts again
        h.session.stop()
        runCurrent()
        val again = h.newSession()
        backgroundScope.async { again.start() }
        runCurrent()
        // The new session shows the move on its way
        assertThat(again.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        // Sent again once, under its own id, by the post's writes, not a second time by the new session
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2").inOrder()
        // A new tap numbers above the move on its way: a new move, not the same one again
        assertThat(h.write(to = again).ok()).isTrue()
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2", "spiral-write-3").inOrder()
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(3)
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a write whose send the session's stop cut short stays on its way and is sent again under its id, its echo in the next session`() = runTest {
        val h = started()
        val never = CompletableDeferred<Result<EventId>>()
        h.send = { if (h.sent.size == 1) never.await() else Result.success(EventId("\$sent${h.sent.size}")) }
        val answer = backgroundScope.async { h.write() }
        runCurrent()
        // The person leaves the room while the send is on its way
        h.session.stop()
        runCurrent()
        assertThat(answer.await().ok()).isFalse()
        val again = h.newSession()
        backgroundScope.async { again.start() }
        runCurrent()
        assertThat(again.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2").inOrder()
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a write that may have been sent whose event comes back under its transaction id is never sent again, and leaves once back`() = runTest {
        val h = started()
        h.send = { Result.failure(SpiralRawSendException.MaybeSent()) }
        assertThat(h.write().ok()).isTrue()
        // Offline past the server's memory of the id: a send again would be a second event. The one that landed comes back by sync, with
        // the id the server kept for this device
        h.hearOwn(aSpiralAppPostSnapshot(stateJson = """{"n":2}""", knownCount = 2), "\$landed", "spiral-write-2")
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":2}""", 2, true))
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a write that may have been sent whose event comes back while nobody shows the post is settled by the next session, sent no more`() =
        runTest {
            val h = started()
            h.send = { Result.failure(SpiralRawSendException.MaybeSent()) }
            assertThat(h.write().ok()).isTrue()
            h.session.stop()
            runCurrent()
            // Our event comes back with its transaction id while nobody shows the post: no fold holds it for the post, so it is sent again
            // under its id, which the server keeps as one event
            h.hearOwn(aSpiralAppPostSnapshot(stateJson = """{"n":2}""", knownCount = 2), "\$landed", "spiral-write-2")
            advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
            runCurrent()
            assertThat(h.transactionIds.toSet()).containsExactly("spiral-write-2")
            // The next session's first read settles it by its transaction id, as Rust says: no echo left, and it is sent no more
            val again = h.newSession()
            backgroundScope.async { again.start() }
            runCurrent()
            assertThat(again.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":2}""", 2, true))
            val sends = h.sent.size
            advanceTimeBy(10.minutes)
            runCurrent()
            assertThat(h.sent).hasSize(sends)
            assertThat(h.told).isEmpty()
        }

    @Test
    fun `the own event returning through a read settles a write that may have been sent, and it is sent no more`() = runTest {
        val h = started()
        h.send = { Result.failure(SpiralRawSendException.MaybeSent()) }
        assertThat(h.write().ok()).isTrue()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        // Never heard live: the event is in the room, and a read of the post's relations brings it in, its transaction id with it
        h.snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":2}""", knownCount = 2)
        h.ownBack["spiral-write-2"] = "\$landed"
        h.session.personAsked()
        runCurrent()
        assertThat(h.fold.returned.map { it.first.transactionId }).contains("spiral-write-2")
        // The room's state, no echo left: the read brought history in, so it is shown as caught up
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":2}""", 2, true, catchUp = true))
        assertThat(h.writes.of(h.room.roomId, post).pending).isEmpty()
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a copy of a write made after the server forgot its id is redacted quietly, and the write counts through the first`() = runTest {
        val h = started()
        h.send = { if (h.sent.size == 1) Result.failure(SpiralRawSendException.MaybeSent()) else Result.success(EventId("\$copy")) }
        // The first try did land, as $first; its answer was lost, and the resend after a long gap made a second event
        h.settle = { eventId, _, _ -> Result.success(if (eventId == "\$copy") SpiralWriteOutcome.Duplicate("\$copy") else SpiralWriteOutcome.Landed) }
        assertThat(h.write().ok()).isTrue()
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        // Both come back; the first holds the transaction id first
        h.ownBack["spiral-write-2"] = "\$first"
        h.hear(aSpiralAppPostSnapshot(stateJson = """{"n":2}""", knownCount = 2), listOf("\$first", "\$copy"))
        runCurrent()
        assertThat(h.redactions).containsExactly(EventId("\$copy"))
        assertThat(h.fold.settled.map { it.first }).contains("\$copy")
        assertThat(h.writes.of(h.room.roomId, post).pending).isEmpty()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":2}""", 2, true))
        assertThat(h.told).isEmpty()
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        assertThat(h.redactions).hasSize(1)
    }

    @Test
    fun `a write that may have been sent stops being sent once the person left the room, and is let go`() = runTest {
        val h = started()
        h.send = { Result.failure(SpiralRawSendException.MaybeSent()) }
        assertThat(h.write().ok()).isTrue()
        h.own.givenRoomInfo(aRoomInfo(currentUserMembership = CurrentUserMembership.LEFT))
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
        // The session still shows the post: the person hears the move didn't count, once
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        h.own.assertDestroyed()
    }

    @Test
    fun `a write that may have been sent stops being sent once its post is gone, with no line`() = runTest {
        val h = started()
        h.send = { Result.failure(SpiralRawSendException.MaybeSent()) }
        assertThat(h.write().ok()).isTrue()
        h.session.stop()
        // The post is redacted while nobody shows it
        h.read = { Result.success(SpiralEventWithRelations("""{"content":{},"unsigned":{"redacted_because":{"type":"m.room.redaction"}}}""", emptyList())) }
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a write that may have been sent is sent again with a wait that doubles up to 60 s`() = runTest {
        val h = started()
        val at = mutableListOf<Long>()
        h.send = {
            at += testScheduler.currentTime
            Result.failure(SpiralRawSendException.MaybeSent())
        }
        assertThat(h.write().ok()).isTrue()
        advanceTimeBy(5.minutes)
        runCurrent()
        val waits = at.zipWithNext { a, b -> (b - a) / 1000 }
        assertThat(waits.take(8)).containsExactly(2L, 4L, 8L, 16L, 32L, 60L, 60L, 60L).inOrder()
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a room the client can't look up for now is tried again later, the write kept, never taken back`() = runTest {
        val h = started()
        h.send = { if (h.sent.size == 1) Result.failure(SpiralRawSendException.MaybeSent()) else Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write().ok()).isTrue()
        h.getRoomFails = true
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        h.getRoomFails = false
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT * 2)
        runCurrent()
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2").inOrder()
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a move that didn't count while nobody shows the post is said by the next session that shows it, not before`() = runTest {
        val h = started()
        // Its resend fails for good: the move doesn't count
        h.send = {
            val failure = SpiralRawSendException.Other("the room's send queue is disabled")
            Result.failure(if (h.sent.size == 1) SpiralRawSendException.MaybeSent() else failure)
        }
        assertThat(h.write(from = untouched).ok()).isTrue()
        h.session.stop()
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        assertThat(h.told).isEmpty()
        val again = h.newSession()
        backgroundScope.async { again.start() }
        runCurrent()
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        // Taken back: the room's state, no echo
        assertThat(again.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
        // Said once: a third session of the post doesn't say it again
        again.stop()
        val third = h.newSession()
        backgroundScope.async { third.start() }
        runCurrent()
        assertThat(h.told).hasSize(1)
    }

    @Test
    fun `two live sessions of a post, the later one stopping first, and a write that may have been sent and then fails reaches the one left`() = runTest {
        val h = started()
        // The same post in a second timeline of the room (the pinned list, a thread), the room's own staying live under it
        val pinned = h.newSession()
        backgroundScope.async { pinned.start() }
        runCurrent()
        // Its resend fails for good: the move doesn't count
        h.send = {
            val failure = SpiralRawSendException.Other("the room's send queue is disabled")
            Result.failure(if (h.sent.size == 1) SpiralRawSendException.MaybeSent() else failure)
        }
        assertThat(h.write(to = pinned, from = untouched).ok()).isTrue()
        // The room's session shows the move on its way
        runCurrent()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", 2, true))
        // Back from the pinned list: its session stops, the room's goes on
        pinned.stop()
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.sent).hasSize(2)
        // Taken back where it is still shown, and said there, once
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        // A new tap in the room's session numbers from the room, not over a forgotten write
        h.send = { Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write().ok()).isTrue()
        assertThat(h.transactionIds.last()).isEqualTo("spiral-write-2")
    }

    @Test
    fun `a start whose reader can't be made holds nothing of the post's writes on their way`() = runTest {
        val h = Harness(this)
        h.making = CompletableDeferred<Unit>().apply { completeExceptionally(IllegalStateException("the room closed")) }
        val starting = backgroundScope.async { runCatchingExceptions { h.session.start() } }
        runCurrent()
        assertThat(starting.await().isFailure).isTrue()
        assertThat(h.writes.of(h.room.roomId, post).holders).isEmpty()
    }

    @Test
    fun `a post read that fails doesn't stop a write that may have been sent from being sent again`() = runTest {
        val h = started()
        h.send = { if (h.sent.size == 1) Result.failure(SpiralRawSendException.MaybeSent()) else Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write().ok()).isTrue()
        h.read = { Result.failure(IllegalStateException("a network blip")) }
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.transactionIds).containsExactly("spiral-write-2", "spiral-write-2").inOrder()
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a lost write's resend whose room the client can't look up for now waits and goes, never taken back`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.losesFirstWrite(SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true))
        h.getRoomFails = true
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.redactions).isEmpty()
        assertThat(h.sent).hasSize(1)
        h.getRoomFails = false
        advanceTimeBy(SpiralPostWritesOnTheWay.MAYBE_SENT_FIRST_WAIT)
        runCurrent()
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        assertThat(h.transactionIds.last()).isEqualTo("spiral-resend-1")
        assertThat(h.told).isEmpty()
    }

    @Test
    fun `a move goes out under the SDK's id`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.send = { Result.success(EventId("\$x")) }
        assertThat(h.write().ok()).isTrue()
        val seq = h.built.single().seq
        assertThat(h.transactionIds).containsExactly("spiral-write-$seq")
        // Sent: kept
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"ops":1}""", seq, true))
    }

    @Test
    fun `a lost write the SDK refuses to send again leaves, tells the post's notice and redacts its event, once more if that fails`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { _, _, _ -> Result.success(SpiralWriteOutcome.Refused(SpiralResendRefusal.WouldOverwrite, redactEventId = "\$sent1")) }
        h.redactResult = { Result.failure(IllegalStateException("offline")) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        assertThat(h.sent).hasSize(1)
        // Tried, once more, then given up
        assertThat(h.redactions).containsExactly(EventId("\$sent1"), EventId("\$sent1"))
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `a lost write another one superseded leaves silently, its event redacted`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { _, _, _ -> Result.success(SpiralWriteOutcome.Superseded(redactEventId = "\$sent1")) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.told).isEmpty()
        assertThat(h.sent).hasSize(1)
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `a lost write the SDK refuses is still redacted when the person closes the post on its way, through a room handle of its own`() = runTest {
        redactionOutlivesThePost(SpiralWriteOutcome.Refused(SpiralResendRefusal.WouldOverwrite, redactEventId = "\$sent1"))
        assertThat(toldLast).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
    }

    @Test
    fun `a lost write another one superseded is still redacted when the person closes the post on its way`() = runTest {
        redactionOutlivesThePost(SpiralWriteOutcome.Superseded(redactEventId = "\$sent1"))
        assertThat(toldLast).isEmpty()
    }

    /** The notices the last [redactionOutlivesThePost] heard. */
    private val toldLast = mutableListOf<SpiralPostNotice>()

    /**
     * The SDK settles our first write as [outcome]; the person closes the post while its lost event is being redacted. The redaction
     * still answers, or the lost move stays in the room as its latest event, and both room lists show it as played.
     */
    private suspend fun TestScope.redactionOutlivesThePost(outcome: SpiralWriteOutcome) {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { _, _, _ -> Result.success(outcome) }
        val redacting = CompletableDeferred<Unit>()
        h.redactWait = { redacting.await() }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        h.session.stop()
        h.roomScope.cancel()
        runCurrent()
        redacting.complete(Unit)
        runCurrent()
        assertThat(h.redactionsDone).containsExactly(EventId("\$sent1"))
        h.own.assertDestroyed()
        toldLast.clear()
        toldLast += h.told
    }

    @Test
    fun `a slow roster doesn't hold the first send past the app's second, the move names whom the room has loaded, the roster after`() = runTest {
        val h = started()
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)))))
        val roster = CompletableDeferred<Unit>()
        h.rosterWait = { roster.await() }
        val asked = currentTime
        assertThat(h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""").ok()).isTrue()
        // From the post's request to the send: under the second the shell's 5 s leaves above the SDK's own 4 s
        assertThat(currentTime - asked).isLessThan(1_000L)
        assertThat(h.sent).hasSize(1)
        // Nobody loaded to name: the SDK is handed only whom the room has
        assertThat(h.fold.summaries.single().joined).containsExactly(me)
        assertThat(h.built.single().mentions).isEmpty()
        // The roster was asked for once, behind the move; once in, the next move names them
        roster.complete(Unit)
        runCurrent()
        assertThat(h.memberUpdates).isEqualTo(1)
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)), aRoomMember(UserId(bob)))))
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        assertThat(h.fold.summaries.last().joined).containsExactly(me, bob)
        assertThat(h.built.last().mentions).containsExactly(bob)
        assertThat(h.memberUpdates).isEqualTo(1)
    }

    @Test
    fun `a roster load that fails in a network blip is asked for again by the next move, and the move after it lands names them`() = runTest {
        val h = started()
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)))))
        var loads = 0
        h.rosterWait = {
            loads++
            if (loads == 1) throw IllegalStateException("offline")
            h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)), aRoomMember(UserId(bob)))))
        }
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        runCurrent()
        assertThat(loads).isEqualTo(1)
        assertThat(h.built.single().mentions).isEmpty()
        // The failed load isn't the roster: the next move asks for it again
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        runCurrent()
        assertThat(loads).isEqualTo(2)
        assertThat(h.built.last().mentions).isEmpty()
        // Once in, the next move names them, and the roster isn't asked for again
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        runCurrent()
        assertThat(h.built.last().mentions).containsExactly(bob)
        assertThat(loads).isEqualTo(2)
    }

    @Test
    fun `a lost write whose resend fails tells the post's notice, its lost event redacted once, and is never sent a third time`() = runTest {
        resendFails(IllegalStateException("offline"))
    }

    @Test
    fun `a lost write whose resend the room refuses for its devices is let go, its move didn't count, and the room says its line`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.losesFirstWrite(SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true))
        h.send = { if (h.sent.size == 2) Result.failure(bobsDevices) else Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        advanceTimeBy(10.minutes)
        runCurrent()
        assertThat(h.sent).containsExactly(h.sent.first(), """{"resent":"as built"}""").inOrder()
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        // Known not to count (its event redacted, never sent again): said, with the room's line, as iOS (only a maybe-sent write is silent)
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        assertThat(h.lines).containsExactly(bobsDevices)
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    /** The SDK says the first write lost its seq and is to be sent again as [resent]; any later one landed. */
    private fun Harness.losesFirstWrite(resent: SpiralPendingWrite) {
        settle = { eventId, _, _ ->
            Result.success(
                if (eventId == "\$sent1") {
                    SpiralWriteOutcome.Resend(write = resent, echoStateJson = "{}", contentJson = """{"resent":"as built"}""", redactEventId = "\$sent1")
                } else {
                    SpiralWriteOutcome.Landed
                }
            )
        }
    }

    private suspend fun TestScope.resendFails(failure: Throwable) {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        val resent = SpiralPendingWrite(opJson = """{"set":{"path":["x"],"value":1}}""", seq = 5, transactionId = "spiral-resend-1", isResend = true)
        h.settle = { eventId, _, _ ->
            Result.success(
                if (eventId == "\$sent1") {
                    SpiralWriteOutcome.Resend(write = resent, echoStateJson = "{}", contentJson = """{"resent":"as built"}""", redactEventId = "\$sent1")
                } else {
                    SpiralWriteOutcome.Landed
                }
            )
        }
        h.send = { if (h.sent.size == 2) Result.failure(failure) else Result.success(EventId("\$sent${h.sent.size}")) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.sent).containsExactly(h.sent.first(), """{"resent":"as built"}""").inOrder()
        assertThat(h.told).containsExactly(SpiralPostNotice.MoveDidNotCount(post))
        assertThat(h.redactions).containsExactly(EventId("\$sent1"))
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
        // Heard again, it is settled no more: nothing on its way, nothing sent
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.sent).hasSize(2)
        assertThat(h.told).hasSize(1)
    }

    @Test
    fun `a write the SDK finds gone leaves silently, nothing sent again or redacted`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { _, _, _ -> Result.success(SpiralWriteOutcome.Gone) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.sent).hasSize(1)
        assertThat(h.redactions).isEmpty()
        assertThat(h.told).isEmpty()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `a write the SDK can't settle leaves as back, nothing sent again, redacted or told`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { _, _, _ -> Result.failure(IllegalStateException("the fold failed")) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.fold.settled.map { it.first }).containsExactly("\$sent1")
        assertThat(h.sent).hasSize(1)
        assertThat(h.redactions).isEmpty()
        assertThat(h.told).isEmpty()
        assertThat(h.session.shared.value).isEqualTo(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    }

    @Test
    fun `a returned write is settled once per event id, heard live and then again through a read`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(knownCount = 1) }
        assertThat(h.write().ok()).isTrue()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        h.read = { Result.success(SpiralEventWithRelations("post", listOf(relation("\$sent1", 2)))) }
        h.session.markStale()
        h.session.readIfStale()
        runCurrent()
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.fold.settled.map { it.first }).containsExactly("\$sent1")
        // Asked with the write as it went, and nothing else on its way
        assertThat(h.fold.settled.single().second.isResend).isFalse()
        assertThat(h.fold.settled.single().third).isEmpty()
    }

    @Test
    fun `the echo's seq is the highest on the way, a resend in an older one's place too`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(stateJson = """{"n":1}""", knownCount = 1) }
        h.settle = { eventId, write, _ ->
            Result.success(
                if (eventId == "\$sent1") {
                    SpiralWriteOutcome.Resend(write.copy(seq = 4, isResend = true), echoStateJson = "{}", contentJson = "{}", redactEventId = eventId)
                } else {
                    SpiralWriteOutcome.Landed
                }
            )
        }
        assertThat(h.write().ok()).isTrue()
        assertThat(h.write().ok()).isTrue()
        // Seq 2 and 3 on their way; 2 comes back lost and goes again as 4, in its place before 3
        h.hear(h.snapshot, listOf("\$sent1"))
        runCurrent()
        assertThat(h.handed.last().map { it.seq }).containsExactly(4L, 3L).inOrder()
        assertThat((h.session.shared.value as SpiralPostShared.Vouched).seq).isEqualTo(4)
    }

    @Test
    fun `a write refused because the post isn't read asks for a read as the person's`() = runTest {
        val h = started { read = { Result.failure(IllegalStateException("offline")) } }
        fun asked() = h.fold.told.count { it.second == SpiralReadEvent.PersonAsked }
        assertThat(asked()).isEqualTo(0)
        assertThat(h.write().code()).isEqualTo("unavailable")
        runCurrent()
        assertThat(asked()).isEqualTo(1)
    }

    @Test
    fun `a write the fold refuses is rejected, sends nothing and spends no token`() = runTest {
        val h = started()
        h.refusal = SpiralWriteRefusal.NotOwner
        assertThat(h.write().code()).isEqualTo("rejected")
        h.refusal = SpiralWriteRefusal.StateTooLarge
        assertThat(h.write().code()).isEqualTo("rejected")
        h.refusal = null
        h.actionRefusal = SpiralWriteRefusal.ActionTooLarge
        assertThat(h.write().code()).isEqualTo("rejected")
        h.actionRefusal = null
        assertThat(h.sent).isEmpty()
        // The refused ones poisoned nothing: a whole bucket still goes
        repeat(10) { assertThat(h.write().ok()).isTrue() }
    }

    @Test
    fun `a write on a post at the bound, or cut there, is full, not rejected, and sends nothing`() = runTest {
        val h = started()
        h.refusal = SpiralWriteRefusal.TooManyActions
        val answer = h.write()
        assertThat(answer.ok()).isFalse()
        assertThat(answer.code()).isEqualTo("full")
        assertThat(h.sent).isEmpty()
    }

    @Test
    fun `a re-read's mark reaches the shown state, and a take-back after it is live`() = runTest {
        val h = started { snapshot = aSpiralAppPostSnapshot(knownCount = 1) }
        assertThat((h.session.shared.value as SpiralPostShared.Vouched).catchUp).isTrue()
        h.send = { Result.failure(IllegalStateException("offline")) }
        h.write()
        assertThat((h.session.shared.value as SpiralPostShared.Vouched).catchUp).isFalse()
    }

    @Test
    fun `a write the crate's bucket refuses is rejected and sends nothing, the bucket asked in seconds`() = runTest {
        val h = started()
        assertThat(h.write().ok()).isTrue()
        h.bucketAllows = false
        assertThat(h.write().code()).isEqualTo("rejected")
        advanceTimeBy(310)
        h.bucketAllows = true
        assertThat(h.write().ok()).isTrue()
        assertThat(h.sent).hasSize(2)
        assertThat(h.bucketAsked.last() - h.bucketAsked.first()).isWithin(1e-9).of(0.31)
    }

    @Test
    fun `an operation that isn't there is rejected`() = runTest {
        val h = started()
        assertThat(reply(h.session.answer("state.shared.write", """{"summary":{}}""", touched)).code()).isEqualTo("rejected")
        assertThat(reply(h.session.answer("state.shared.write", "not json", touched)).code()).isEqualTo("rejected")
    }

    // ---- whom a write pings (W9 § 3.3 step 7, § 3.5): the SDK's write summary decides, from what the session hands it

    @Test
    fun `a write hands the SDK its summary, the touch, the joined people and the writes on their way, and sends what it answers`() = runTest {
        val h = started()
        h.summarize = { _, _, _, _ -> Result.success(SpiralWriteSummary("""{"line":"rewritten"}""", listOf(carol), listOf("\$bobMoved"))) }
        h.write(summary = """{"line":"Your move","notify":"ping","notify_users":["$carol"]}""")
        val asked = h.fold.summaries.single()
        assertThat(asked.summaryJson).isEqualTo("""{"line":"Your move","notify":"ping","notify_users":["$carol"]}""")
        assertThat(asked.touched).isTrue()
        assertThat(asked.joined).containsExactly(me, bob, carol)
        assertThat(asked.pending).isEmpty()
        assertThat(h.built.single().summary).isEqualTo("""{"line":"rewritten"}""")
        assertThat(h.built.single().mentions).containsExactly(carol)
        // The next write, untouched, hands the first one on its way with whom it pinged and which move it answered
        h.write(summary = "{}", from = untouched)
        val next = h.fold.summaries.last()
        assertThat(next.touched).isFalse()
        assertThat(next.pending.single().mentions).containsExactly(carol)
        assertThat(next.pending.single().answers).containsExactly("\$bobMoved")
    }

    @Test
    fun `a write with no summary loads no roster and hands the SDK nobody`() = runTest {
        val h = started()
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)))))
        h.write()
        assertThat(h.fold.summaries.single().summaryJson).isNull()
        assertThat(h.fold.summaries.single().joined).isEmpty()
        assertThat(h.memberUpdates).isEqualTo(0)
    }

    @Test
    fun `a summary the SDK refuses is rejected, sends nothing and spends no token`() = runTest {
        val h = started()
        h.summarize = { _, _, _, _ -> Result.failure(SpiralWriteRefusedException(SpiralWriteRefusal.NotASummary)) }
        assertThat(h.write(summary = """{"notify":"ping"}""").code()).isEqualTo("rejected")
        assertThat(h.sent).isEmpty()
        assertThat(h.bucketAsked).isEmpty()
    }

    @Test
    fun `a write whose op and summary are both bad gets the summary's refusal, its op never numbered`() = runTest {
        // The order agreed with iOS (posts crate P6): writeSummary, then prepareWrite, so both apps answer one bad write alike
        val h = started()
        h.refusal = SpiralWriteRefusal.TooManyActions
        h.summarize = { _, _, _, _ -> Result.failure(SpiralWriteRefusedException(SpiralWriteRefusal.NotASummary)) }
        val numbered = h.handed.size
        val answer = h.write(summary = """{"notify":"ping"}""")
        assertThat(answer.code()).isEqualTo("rejected")
        assertThat(answer["message"]!!.jsonPrimitive.content).isEqualTo("NotASummary")
        assertThat(h.handed.size).isEqualTo(numbered)
        assertThat(h.sent).isEmpty()
        assertThat(h.bucketAsked).isEmpty()
    }

    @Test
    fun `a write whose send fails is no longer on its way, so what it answered is the SDK's to give again`() = runTest {
        val h = started()
        h.summarize = { summary, _, _, _ -> Result.success(SpiralWriteSummary(summary, listOf(bob), listOf("\$bobMoved"))) }
        h.send = { Result.failure(IllegalStateException("offline")) }
        h.write(summary = """{"notify":"ping"}""", from = untouched)
        h.send = { Result.success(EventId("\$x")) }
        h.write(summary = """{"notify":"ping"}""", from = untouched)
        assertThat(h.fold.summaries.last().pending).isEmpty()
        assertThat(h.built.last().mentions).containsExactly(bob)
    }

    // ---- the private corner

    @Test
    fun `the private corner keeps an object of at most 8 KiB, whole`() = runTest {
        val h = started()
        assertThat(reply(h.session.answer("state.private.write", """{"state":{"seal":"abc"}}""", touched)).ok()).isTrue()
        assertThat(h.session.answer("state.private.read", "null", touched)).isEqualTo("""{"ok":true,"data":{"state":{"seal":"abc"}}}""")
        val big = "x".repeat(8_192)
        assertThat(reply(h.session.answer("state.private.write", """{"state":{"s":"$big"}}""", touched)).code()).isEqualTo("rejected")
        assertThat(reply(h.session.answer("state.private.write", """{"state":[1]}""", touched)).code()).isEqualTo("rejected")
        runCurrent()
        assertThat(h.privateStore.states[post]).isEqualTo("""{"seal":"abc"}""")
    }

    @Test
    fun `a private corner that can't be read is unavailable, never empty`() = runTest {
        val h = started()
        h.privateStore.failure = IllegalStateException("disk")
        assertThat(reply(h.session.answer("state.private.read", "null", touched)).code()).isEqualTo("unavailable")
    }

    // ---- the gate, the touch, the feel

    @Test
    fun `a method not granted is rejected, whatever the shell let through`() = runTest {
        val h = started()
        val narrow = FakeSpiralPostInstance(granted = mapOf("state.shared.read" to SpiralAppCapability.StateSharedRead))
        assertThat(reply(h.session.answer("state.shared.write", """{"op":{}}""", narrow)).code()).isEqualTo("rejected")
        assertThat(reply(h.session.answer("net.fetch", "null", touched))["message"]!!.jsonPrimitive.content).isEqualTo("not granted: net.fetch")
        assertThat(h.sent).isEmpty()
    }

    @Test
    fun `haptics buzz only when the crate's touches allow, asked in seconds, and always answer ok`() = runTest {
        val h = started()
        var now = 0L
        var allows = true
        val touches = FakeSpiralPostTouches(allowsHapticResult = { allows })
        val instance = FakeSpiralPostInstance(activation = SpiralPostActivation({ now }, touches))
        assertThat(reply(h.session.answer("ui.haptic", """{"strength":"heavy"}""", instance)).ok()).isTrue()
        allows = false
        now = 110
        assertThat(reply(h.session.answer("ui.haptic", """{"strength":"heavy"}""", instance)).ok()).isTrue()
        assertThat(instance.haptics).containsExactly(SpiralHapticStrength.Heavy)
        assertThat(touches.calls).containsExactly("allowsHaptic" to 0.0, "allowsHaptic" to 0.11).inOrder()
    }

    @Test
    fun `expand asks the crate's touches, in seconds, and is refused in iOS's words when they say no`() = runTest {
        val h = started()
        var now = 0L
        var consumes = false
        val touches = FakeSpiralPostTouches(consumeForExpandResult = { consumes })
        val instance = FakeSpiralPostInstance(activation = SpiralPostActivation({ now }, touches))
        val refused = reply(h.session.answer("ui.expand", "null", instance))
        assertThat(refused.code()).isEqualTo("rejected")
        assertThat(refused["message"]!!.jsonPrimitive.content).isEqualTo("needs a tap on the post in the last 5 s")
        consumes = true
        now = 1_500
        assertThat(reply(h.session.answer("ui.expand", "null", instance)).ok()).isTrue()
        assertThat(instance.expands).isEqualTo(1)
        assertThat(touches.calls).containsExactly("consumeForExpand" to 0.0, "consumeForExpand" to 1.5).inOrder()
    }

    @Test
    fun `a stopped session answers gone and gives its reader back`() = runTest {
        val h = started()
        h.session.stop()
        runCurrent()
        assertThat(reply(h.session.answer("state.shared.read", "null", touched)).code()).isEqualTo("gone")
        // The reader is the feed's: put away, not closed
        assertThat(h.fold.isClosed).isFalse()
    }

    // ---- members (W9 § 3.2)

    @Test
    fun `members are the joined people without agents, with their names and pictures`() = runTest {
        val h = started()
        h.room.givenRoomMembersState(
            RoomMembersState.Ready(
                persistentListOf(
                    aRoomMember(UserId(me), displayName = "Me", avatarUrl = "mxc://a/me"),
                    aRoomMember(UserId(bob), displayName = "Sasha", isNameAmbiguous = true),
                    aRoomMember(UserId("@agent-x:server.org"), displayName = "Agent"),
                    aRoomMember(UserId(carol), membership = io.element.android.libraries.matrix.api.room.RoomMembershipState.INVITE),
                ),
            ),
        )
        val members = reply(h.session.answer("members.basic.read", "null", touched))["data"]!!.jsonObject["members"]!!.jsonArray
        assertThat(members.toString()).isEqualTo(
            """[{"userId":"$me","displayName":"Me","avatarUrl":"data:image/jpeg;base64,AQID"},{"userId":"$bob","displayName":"Sasha ($bob)"}]"""
        )
    }

    @Test
    fun `a roster of one is loaded once before it is answered, and a slow picture is left out`() = runTest {
        val h = started()
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me), avatarUrl = "mxc://a/me"))))
        h.thumbnail = { awaitCancellation() }
        val answer = backgroundScope.async { h.session.answer("members.basic.read", "null", touched) }
        advanceTimeBy(SpiralPostMembers.AVATAR_WAIT.inWholeMilliseconds + 1)
        assertThat(reply(answer.await())["data"]!!.jsonObject["members"].toString()).isEqualTo("""[{"userId":"$me"}]""")
        assertThat(h.memberUpdates).isEqualTo(1)
        // Still one person: no other read or write pays a round trip for it
        h.thumbnail = { Result.success(byteArrayOf(1)) }
        h.session.answer("members.basic.read", "null", touched)
        h.write(summary = """{"notify":"ping","notify_users":["$bob"]}""")
        assertThat(h.memberUpdates).isEqualTo(1)
    }

    @Test
    fun `a big room's pictures load eight at a time, and one that failed isn't asked for again for five minutes`() = runTest {
        val h = started()
        val people = (1..30).map { aRoomMember(UserId("@p$it:server.org"), avatarUrl = "mxc://a/p$it") }
        h.room.givenRoomMembersState(RoomMembersState.Ready((listOf(aRoomMember(UserId(me))) + people).toImmutableList()))
        var running = 0
        var most = 0
        h.thumbnail = { source ->
            running++
            most = maxOf(most, running)
            delay(100)
            running--
            if (source == MediaSource("mxc://a/p1")) Result.failure(IllegalStateException("gone")) else Result.success(byteArrayOf(1))
        }
        val answer = backgroundScope.async { h.session.answer("members.basic.read", "null", touched) }
        advanceTimeBy(SpiralPostMembers.AVATAR_WAIT.inWholeMilliseconds + 1)
        answer.await()
        assertThat(most).isEqualTo(SpiralPostMembers.MAX_AVATAR_LOADS)
        // What came back is kept; the failed one isn't asked for again soon
        val asked = h.thumbnailLoads
        h.session.answer("members.basic.read", "null", touched)
        assertThat(h.thumbnailLoads).isEqualTo(asked)
        advanceTimeBy(SpiralPostMembers.AVATAR_RETRY.inWholeMilliseconds)
        h.session.answer("members.basic.read", "null", touched)
        assertThat(h.thumbnailLoads).isEqualTo(asked + 1)
    }

    @Test
    fun `a change in the people reaches a started post as members changed, filtered as the roster is`() = runTest {
        val h = Harness(this)
        val changes = mutableListOf<String>()
        backgroundScope.launch { h.session.membersChanges().collect { changes += it } }
        runCurrent()
        // Before the session started: nothing
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)), aRoomMember(UserId(bob)))))
        runCurrent()
        assertThat(changes).isEmpty()
        backgroundScope.async { h.session.start() }
        runCurrent()
        // Carol joins, an agent joins, Dan is only invited
        h.room.givenRoomMembersState(
            RoomMembersState.Ready(
                persistentListOf(
                    aRoomMember(UserId(me)),
                    aRoomMember(UserId(bob)),
                    aRoomMember(UserId(carol), displayName = "Carol"),
                    aRoomMember(UserId("@agent-x:server.org")),
                    aRoomMember(UserId("@dan:server.org"), membership = io.element.android.libraries.matrix.api.room.RoomMembershipState.INVITE),
                ),
            ),
        )
        runCurrent()
        assertThat(changes).containsExactly("""{"members":[{"userId":"$me"},{"userId":"$bob"},{"userId":"$carol","displayName":"Carol"}]}""")
        // A new name is not a new roster
        h.room.givenRoomMembersState(
            RoomMembersState.Ready(
                persistentListOf(aRoomMember(UserId(me)), aRoomMember(UserId(bob), displayName = "Bob"), aRoomMember(UserId(carol), displayName = "Carol")),
            ),
        )
        runCurrent()
        assertThat(changes).hasSize(1)
        // Stopped: nothing more
        h.session.stop()
        h.room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(UserId(me)), aRoomMember(UserId(bob)))))
        runCurrent()
        assertThat(changes).hasSize(1)
    }

    // ---- start and stop (one owner of the feed's count)

    @Test
    fun `a start cancelled on its way leaves the session startable, and a stop after it gives the reader back`() = runTest {
        val h = Harness(this)
        h.making = CompletableDeferred()
        val first = backgroundScope.async { h.session.start() }
        runCurrent()
        first.cancel()
        h.making!!.complete(Unit)
        runCurrent()
        // Started again: it works
        h.session.start()
        runCurrent()
        assertThat(h.session.answer("state.shared.read", "null", touched)).isEqualTo("""{"ok":true,"data":{"state":{"n":1},"seq":1}}""")
        h.session.stop()
        runCurrent()
        // Balanced: once the newer posts push it out, the feed closes the reader nobody holds
        (0..DefaultSpiralPostFeed.MAX_IDLE_READERS).map { EventId("\$other$it") }.forEach {
            h.feed.acquire(it, "en")
            h.feed.release(it)
        }
        runCurrent()
        assertThat(h.fold.isClosed).isTrue()
    }

    @Test
    fun `a stop while its start takes the reader gives the reader back and holds nothing of the post`() = runTest {
        val h = Harness(this)
        h.making = CompletableDeferred()
        val starting = backgroundScope.async { h.session.start() }
        runCurrent()
        // The person scrolls away while the reader is being made
        h.session.stop()
        h.making!!.complete(Unit)
        runCurrent()
        starting.await()
        assertThat(h.writes.of(h.room.roomId, post).holders).isEmpty()
        (0..DefaultSpiralPostFeed.MAX_IDLE_READERS).map { EventId("\$other$it") }.forEach {
            h.feed.acquire(it, "en")
            h.feed.release(it)
        }
        runCurrent()
        assertThat(h.fold.isClosed).isTrue()
    }

    @Test
    fun `a start cancelled before it could take the reader takes nothing`() = runTest {
        val h = Harness(this)
        h.making = CompletableDeferred()
        // A start holds the way in; the second is cancelled while it waits behind it
        val first = backgroundScope.async { h.session.start() }
        val second = backgroundScope.async { h.session.start() }
        runCurrent()
        second.cancel()
        h.making!!.complete(Unit)
        runCurrent()
        first.await()
        h.session.stop()
        runCurrent()
        (0..DefaultSpiralPostFeed.MAX_IDLE_READERS).map { EventId("\$other$it") }.forEach {
            h.feed.acquire(it, "en")
            h.feed.release(it)
        }
        runCurrent()
        assertThat(h.fold.isClosed).isTrue()
    }

    @Test
    fun `private writes are all taken and read back at once, and the file is written at most once per 300 ms and on stop`() = runTest {
        val h = started()
        runCurrent()
        val before = h.privateStore.writes
        // The first write goes at once
        h.session.answer("state.private.write", """{"state":{"n":0}}""", touched)
        runCurrent()
        assertThat(h.privateStore.writes - before).isEqualTo(1)
        // A burst after it: every write taken and read back, the file written on the next turn
        (1..19).forEach {
            assertThat(reply(h.session.answer("state.private.write", """{"state":{"n":$it}}""", touched)).ok()).isTrue()
            assertThat(h.session.answer("state.private.read", "null", touched)).isEqualTo("""{"ok":true,"data":{"state":{"n":$it}}}""")
        }
        runCurrent()
        assertThat(h.privateStore.writes - before).isEqualTo(1)
        advanceTimeBy(DefaultSpiralAppPostSession.PRIVATE_FLUSH.inWholeMilliseconds + 1)
        assertThat(h.privateStore.writes - before).isEqualTo(2)
        assertThat(h.privateStore.states[post]).isEqualTo("""{"n":19}""")
        // One more, then the post goes before its turn: written on stop
        h.session.answer("state.private.write", """{"state":{"n":20}}""", touched)
        h.session.stop()
        assertThat(h.privateStore.states[post]).isEqualTo("""{"n":20}""")
        assertThat(h.privateStore.writes - before).isEqualTo(3)
    }
}
