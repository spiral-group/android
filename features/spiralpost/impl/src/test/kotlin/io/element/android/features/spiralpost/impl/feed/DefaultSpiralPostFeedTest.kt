/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.feed

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventOrigin
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralObservedEvent
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostReader
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPreparedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRedaction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReturnedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteOutcome
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteSummary
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPostReader
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPosts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSnapshot
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test

/** The I2 handoff § 2: which post hears which event of the room's feed, and how long a reader lives. */
class DefaultSpiralPostFeedTest {
    private val p1 = EventId("\$p1")
    private val p2 = EventId("\$p2")

    // Events as `<kind>:<id>[:<post>]`, read by the fake fold as the SDK's would
    private fun event(json: String, isUnableToDecrypt: Boolean = false) = SpiralObservedEvent(
        eventId = EventId("\$" + json.split(':')[1]),
        eventType = if (json.startsWith("action")) SPIRAL_ACTION_EVENT_TYPE else "m.room.encrypted",
        eventJson = json,
        timestamp = null,
        origin = SpiralEventOrigin.SYNC,
        isUnableToDecrypt = isUnableToDecrypt,
    )

    private val folds = mutableMapOf<EventId, MutableList<FakeSpiralAppPostReader>>()
    private fun fold(id: EventId) = folds.getValue(id).last()
    private var snapshots: (EventId) -> SpiralAppPostSnapshot = { aSpiralAppPostSnapshot(knownCount = 1) }
    private var reads = 0
    private var relations = emptyList<String>()
    private var actionPostId: (String) -> Result<String?> = { json -> Result.success(json.takeIf { it.startsWith("action:") }?.split(':')?.get(2)) }

    private val posts = postsWith { id -> FakeSpiralAppPostReader(snapshotResult = { Result.success(snapshots(id)) }) }

    // The fake SDK, its folds made by [newReader] and recorded
    private fun postsWith(newReader: (EventId) -> FakeSpiralAppPostReader) = FakeSpiralAppPosts(
        newPostReaderResult = { id, _ -> newReader(id).also { folds.getOrPut(id, ::mutableListOf) += it } },
        redactionResult = { json ->
            Result.success(
                when {
                    json.startsWith("redacted-action:") -> SpiralRedaction(json.split(':')[1], isAction = true)
                    json.startsWith("redacted-enc:") -> SpiralRedaction(json.split(':')[1], isAction = false)
                    else -> null
                }
            )
        },
        actionPostIdResult = { actionPostId(it) },
    )

    private fun TestScope.feed(
        live: Flow<List<SpiralObservedEvent>>,
        observedTypes: MutableList<Set<String>> = mutableListOf(),
        roomScope: CoroutineScope = backgroundScope,
        posts: SpiralAppPosts = this@DefaultSpiralPostFeedTest.posts,
        unconfined: Boolean = true,
    ) = DefaultSpiralPostFeed(
        room = FakeBaseRoom(
            roomCoroutineScope = roomScope,
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    loadOrFetchEventWithRelationsResult = { _, _ ->
                        reads++
                        Result.success(SpiralEventWithRelations("post", relations))
                    },
                    observeResult = { types ->
                        observedTypes += types
                        live
                    },
                ),
            ),
        ),
        posts = posts,
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = unconfined),
        timeSource = testTimeSource,
    )

    @Test
    fun `an action goes to the post it names, a redaction to every post`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val types = mutableListOf<Set<String>>()
        val sut = feed(live, types)
        sut.acquire(p1, "en").refresh()
        sut.acquire(p2, "en").refresh()
        runCurrent()
        assertThat(types).containsExactly(setOf(SPIRAL_ACTION_EVENT_TYPE, "m.room.encrypted"))
        live.emit(listOf(event("action:a1:\$p1"), event("redacted-enc:r1"), event("action:a2:\$p2")))
        runCurrent()
        assertThat(fold(p1).absorbed.last()).containsExactly("redacted-enc:r1", "action:a1:\$p1").inOrder()
        assertThat(fold(p2).absorbed.last()).containsExactly("redacted-enc:r1", "action:a2:\$p2").inOrder()
    }

    @Test
    fun `a post that opens later hears the redactions heard before it`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en")
        runCurrent()
        live.emit(listOf(event("redacted-action:r1"), event("redacted-enc:r2"), event("action:a1:\$p1")))
        runCurrent()
        sut.acquire(p2, "en")
        assertThat(fold(p2).absorbed.first()).containsExactly("redacted-action:r1", "redacted-enc:r2")
    }

    @Test
    fun `an event not decrypted is skipped, unless it is redacted`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en").refresh()
        runCurrent()
        live.emit(listOf(event("utd:u1:\$p1", isUnableToDecrypt = true), event("redacted-enc:u2", isUnableToDecrypt = true)))
        runCurrent()
        assertThat(fold(p1).absorbed.last()).containsExactly("redacted-enc:u2")
    }

    @Test
    fun `at most 2000 redactions are kept, those of encrypted events dropped first`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en")
        runCurrent()
        live.emit(listOf(event("redacted-enc:e0")) + (1..DefaultSpiralPostFeed.MAX_REDACTIONS).map { event("redacted-action:r$it") })
        runCurrent()
        sut.acquire(p2, "en")
        val kept = fold(p2).absorbed.first()
        assertThat(kept).hasSize(DefaultSpiralPostFeed.MAX_REDACTIONS)
        assertThat(kept).doesNotContain("redacted-enc:e0")
        assertThat(kept.first()).isEqualTo("redacted-action:r1")
    }

    @Test
    fun `a hole opened live is read for`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en").refresh()
        runCurrent()
        assertThat(reads).isEqualTo(1)
        snapshots = { aSpiralAppPostSnapshot(knownCount = 3, missingSeqs = listOf(2)) }
        live.emit(listOf(event("action:a3:\$p1")))
        advanceTimeBy(100)
        runCurrent()
        assertThat(reads).isEqualTo(2)
    }

    @Test
    fun `a feed that fails listens again`() = runTest {
        var subscriptions = 0
        val sut = feed(
            flow {
                subscriptions++
                if (subscriptions == 1) error("The cache can't be read")
                emit(listOf(event("action:a1:\$p1")))
            }
        )
        sut.acquire(p1, "en").refresh()
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(subscriptions).isEqualTo(2)
        assertThat(fold(p1).absorbed).contains(listOf("action:a1:\$p1"))
    }

    @Test
    fun `a batch that fails to route doesn't stop the feed`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en").refresh()
        runCurrent()
        actionPostId = { error("The fold broke") }
        live.emit(listOf(event("action:a1:\$p1")))
        runCurrent()
        actionPostId = { json -> Result.success(json.split(':')[2]) }
        live.emit(listOf(event("action:a2:\$p1")))
        runCurrent()
        assertThat(fold(p1).absorbed.last()).containsExactly("action:a2:\$p1")
    }

    @Test
    fun `a reader put away is kept among the last MAX_IDLE_READERS, and closed past them`() = runTest {
        val sut = feed(MutableSharedFlow())
        val ids = (0..DefaultSpiralPostFeed.MAX_IDLE_READERS).map { EventId("\$post$it") }
        ids.forEach { sut.acquire(it, "en") }
        ids.forEach { sut.release(it) }
        runCurrent()
        assertThat(fold(ids.first()).isClosed).isTrue()
        assertThat(ids.drop(1).none { fold(it).isClosed }).isTrue()
        // It comes back: a new reader
        sut.acquire(ids.first(), "en")
        assertThat(folds.getValue(ids.first())).hasSize(2)
        // One shown is never put away, however many go
        val shown = ids[1]
        sut.acquire(shown, "en")
        (100..140).map { EventId("\$other$it") }.forEach {
            sut.acquire(it, "en")
            sut.release(it)
        }
        runCurrent()
        assertThat(fold(shown).isClosed).isFalse()
    }

    @Test
    fun `a post nobody holds any more is told hidden, and shown again when a card takes it back`() = runTest {
        val sut = feed(MutableSharedFlow())
        sut.acquire(p1, "en")
        sut.acquire(p1, "en")
        sut.release(p1)
        runCurrent()
        // One card still shows it
        assertThat(fold(p1).told.map { it.second }).containsExactly(SpiralReadEvent.Shown)
        sut.release(p1)
        runCurrent()
        assertThat(fold(p1).told.map { it.second }).containsExactly(SpiralReadEvent.Shown, SpiralReadEvent.Hidden).inOrder()
        sut.acquire(p1, "en")
        runCurrent()
        assertThat(fold(p1).told.map { it.second })
            .containsExactly(SpiralReadEvent.Shown, SpiralReadEvent.Hidden, SpiralReadEvent.Shown)
            .inOrder()
    }

    @Test
    fun `the person asking for a post is told to its reader, and to none when nobody holds it`() = runTest {
        val sut = feed(MutableSharedFlow())
        sut.personAsked(p1)
        runCurrent()
        assertThat(folds).isEmpty()
        sut.acquire(p1, "en")
        sut.personAsked(p1)
        runCurrent()
        assertThat(fold(p1).told.map { it.second }).containsExactly(SpiralReadEvent.Shown, SpiralReadEvent.PersonAsked).inOrder()
    }

    @Test
    fun `every reader is closed when the room closes`() = runTest {
        val room = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        val sut = feed(MutableSharedFlow(), roomScope = room)
        sut.acquire(p1, "en")
        sut.acquire(p2, "en")
        sut.release(p2)
        room.cancel()
        runCurrent()
        assertThat(fold(p1).isClosed).isTrue()
        assertThat(fold(p2).isClosed).isTrue()
    }

    /** A fold whose snapshot in Ukrainian waits for [gate]: an acquire that switches to it suspends there. */
    private class GatedFold(private val gate: CompletableDeferred<Unit>) : SpiralAppPostReader {
        var isClosed = false
        override suspend fun absorb(rawEvents: List<String>) = Result.success(true)
        override suspend fun snapshot(language: String): Result<SpiralAppPostSnapshot> {
            if (language == "uk") gate.await()
            return Result.success(aSpiralAppPostSnapshot(knownCount = 1))
        }
        override suspend fun writeSummary(summaryJson: String?, touched: Boolean, joined: List<String>, pending: List<SpiralPendingWrite>) =
            Result.failure<SpiralWriteSummary>(AssertionError())
        override suspend fun prepareWrite(opJson: String, pending: List<SpiralPendingWrite>) =
            Result.failure<SpiralPreparedWrite>(AssertionError())
        override suspend fun echoState(pending: List<SpiralPendingWrite>) = Result.failure<String>(AssertionError())
        override suspend fun settleOwnWrite(eventId: String, write: SpiralPendingWrite, pending: List<SpiralPendingWrite>) =
            Result.success<SpiralWriteOutcome>(SpiralWriteOutcome.Landed)
        override suspend fun settleReturnedWrite(write: SpiralPendingWrite, pending: List<SpiralPendingWrite>) =
            Result.success<SpiralReturnedWrite?>(null)
        override suspend fun nextRead(nowSeconds: Double, event: SpiralReadEvent) = Result.success<SpiralReadAction>(
            if (event == SpiralReadEvent.PersonAsked) SpiralReadAction.ReadNow else SpiralReadAction.Idle
        )
        override suspend fun readVerdict() = Result.success(SpiralReadVerdict.Read)
        override fun close() {
            isClosed = true
        }
    }

    private fun gatedPosts(gate: CompletableDeferred<Unit>, made: MutableMap<EventId, MutableList<GatedFold>>) = object : SpiralAppPosts by posts {
        override suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader =
            GatedFold(gate).also { made.getOrPut(postEventId, ::mutableListOf) += it }
    }

    private suspend fun DefaultSpiralPostFeed.churn() = (200..220).map { EventId("\$churn$it") }.forEach {
        acquire(it, "en")
        release(it)
    }

    @Test
    fun `a card shown while another lets go keeps its reader open`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val made = mutableMapOf<EventId, MutableList<GatedFold>>()
        val sut = feed(MutableSharedFlow(), posts = gatedPosts(gate, made))
        // Card B shows the post, read
        sut.acquire(p1, "en").refresh()
        // Card A shows it too, switching to Ukrainian, which waits
        val cardA = backgroundScope.launch { sut.acquire(p1, "uk") }
        runCurrent()
        // Card B goes
        sut.release(p1)
        gate.complete(Unit)
        runCurrent()
        assertThat(cardA.isCompleted).isTrue()
        sut.churn()
        runCurrent()
        assertThat(made.getValue(p1).single().isClosed).isFalse()
    }

    @Test
    fun `an acquire cancelled on its way counts nothing, and its reader is put away`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val made = mutableMapOf<EventId, MutableList<GatedFold>>()
        val sut = feed(MutableSharedFlow(), posts = gatedPosts(gate, made))
        sut.acquire(p1, "en").refresh()
        sut.release(p1)
        val cancelled = backgroundScope.launch { sut.acquire(p1, "uk") }
        runCurrent()
        cancelled.cancel()
        runCurrent()
        // Put away like any other: closed once the newer ones push it out
        sut.churn()
        runCurrent()
        assertThat(made.getValue(p1).single().isClosed).isTrue()
    }

    @Test
    fun `two cards of one post, one gone, keep the reader open whatever goes after`() = runTest {
        val sut = feed(MutableSharedFlow())
        sut.acquire(p1, "en")
        sut.acquire(p1, "en")
        sut.release(p1)
        sut.churn()
        runCurrent()
        assertThat(fold(p1).isClosed).isFalse()
    }

    @Test
    fun `an evicted reader is closed off the caller's thread`() = runTest {
        val sut = feed(MutableSharedFlow(), unconfined = false)
        val ids = (0..DefaultSpiralPostFeed.MAX_IDLE_READERS).map { EventId("\$post$it") }
        ids.forEach { sut.acquire(it, "en") }
        ids.forEach { sut.release(it) }
        // Queued on the computation dispatcher, not closed in release
        assertThat(fold(ids.first()).isClosed).isFalse()
        runCurrent()
        assertThat(fold(ids.first()).isClosed).isTrue()
    }

    @Test
    fun `a feed that ends listens again`() = runTest {
        var subscriptions = 0
        val sut = feed(
            flow {
                subscriptions++
                emit(listOf(event("action:a$subscriptions:\$p1")))
            }
        )
        sut.acquire(p1, "en").refresh()
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(subscriptions).isAtLeast(2)
    }

    /** Posts whose new readers wait for [made] to let them be made, and whose folds' absorb waits for [absorbing]. */
    private inner class SlowPosts(
        val made: CompletableDeferred<Unit> = CompletableDeferred(Unit),
        val absorbing: CompletableDeferred<Unit> = CompletableDeferred(Unit),
    ) : SpiralAppPosts by posts {
        val folds = mutableListOf<SlowFold>()
        override suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader {
            made.await()
            return SlowFold(absorbing).also { folds += it }
        }
    }

    private class SlowFold(private val absorbing: CompletableDeferred<Unit>) : SpiralAppPostReader {
        var isClosed = false
        override suspend fun absorb(rawEvents: List<String>): Result<Boolean> {
            absorbing.await()
            return Result.success(true)
        }
        override suspend fun snapshot(language: String) = Result.success(aSpiralAppPostSnapshot(knownCount = 1))
        override suspend fun writeSummary(summaryJson: String?, touched: Boolean, joined: List<String>, pending: List<SpiralPendingWrite>) =
            Result.failure<SpiralWriteSummary>(AssertionError())
        override suspend fun prepareWrite(opJson: String, pending: List<SpiralPendingWrite>) =
            Result.failure<SpiralPreparedWrite>(AssertionError())
        override suspend fun echoState(pending: List<SpiralPendingWrite>) = Result.failure<String>(AssertionError())
        override suspend fun settleOwnWrite(eventId: String, write: SpiralPendingWrite, pending: List<SpiralPendingWrite>) =
            Result.success<SpiralWriteOutcome>(SpiralWriteOutcome.Landed)
        override suspend fun settleReturnedWrite(write: SpiralPendingWrite, pending: List<SpiralPendingWrite>) =
            Result.success<SpiralReturnedWrite?>(null)
        override suspend fun nextRead(nowSeconds: Double, event: SpiralReadEvent) = Result.success<SpiralReadAction>(
            if (event == SpiralReadEvent.PersonAsked) SpiralReadAction.ReadNow else SpiralReadAction.Idle
        )
        override suspend fun readVerdict() = Result.success(SpiralReadVerdict.Read)
        override fun close() {
            isClosed = true
        }
    }

    @Test
    fun `a reader whose making is cancelled is closed`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val slow = SlowPosts(absorbing = CompletableDeferred())
        val sut = feed(live, posts = slow)
        // A redaction to hand the next reader, whose fold takes it slowly
        sut.acquire(p1, "en")
        runCurrent()
        live.emit(listOf(event("redacted-action:r1")))
        val making = backgroundScope.launch { sut.acquire(p2, "en") }
        runCurrent()
        making.cancel()
        runCurrent()
        assertThat(slow.folds.last().isClosed).isTrue()
    }

    @Test
    fun `the room's close waits for a reader being made, and closes it`() = runTest {
        val room = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        val slow = SlowPosts(made = CompletableDeferred())
        val sut = feed(MutableSharedFlow(), roomScope = room, posts = slow, unconfined = false)
        backgroundScope.launch { sut.acquire(p1, "en") }
        runCurrent()
        room.cancel()
        runCurrent()
        slow.made.complete(Unit)
        runCurrent()
        assertThat(slow.folds.single().isClosed).isTrue()
    }

    @Test
    fun `no reader is made once the room has closed`() = runTest {
        val room = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        val slow = SlowPosts()
        val sut = feed(MutableSharedFlow(), roomScope = room, posts = slow, unconfined = false)
        room.cancel()
        runCurrent()
        // Refused as the room's own work is: a cancellation
        val late = backgroundScope.async {
            try {
                sut.acquire(p1, "en")
                null
            } catch (e: CancellationException) {
                e
            }
        }
        runCurrent()
        assertThat(late.await()).isInstanceOf(CancellationException::class.java)
        assertThat(slow.folds).isEmpty()
    }

    // ---- which actions are back in their post's fold, for a session's writes on their way

    @Test
    fun `an action its post's reader took is back, and heard once the reader has it`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en")
        runCurrent()
        val heard = mutableListOf<Pair<String, Int>>()
        // Told at once, so it says what the reader had when the feed spoke
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { sut.actions.collect { heard += it to fold(p1).absorbed.size } }
        runCurrent()
        live.emit(listOf(event("action:a1:\$p1")))
        runCurrent()
        assertThat(heard).containsExactly("\$a1" to 1)
        assertThat(sut.backOrRedacted(listOf("\$a1", "\$a2"))).containsExactly("\$a1")
    }

    @Test
    fun `a redaction is found before the readers get it, an action only after`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val found = mutableListOf<Set<String>>()
        lateinit var sut: DefaultSpiralPostFeed
        val asking = object : SpiralAppPosts by postsWith({ FakeSpiralAppPostReader() }) {
            override suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader =
                object : SpiralAppPostReader by FakeSpiralAppPostReader() {
                    override suspend fun absorb(rawEvents: List<String>): Result<Boolean> {
                        found += sut.backOrRedacted(listOf("r1", "\$a1"))
                        return Result.success(true)
                    }
                }
        }
        sut = feed(live, posts = asking)
        sut.acquire(p1, "en")
        runCurrent()
        live.emit(listOf(event("redacted-action:r1"), event("action:a1:\$p1")))
        runCurrent()
        assertThat(found).containsExactly(setOf("r1"))
        assertThat(sut.backOrRedacted(listOf("r1", "\$a1"))).containsExactly("r1", "\$a1")
    }

    @Test
    fun `an action whose fold failed to take it is neither back nor heard`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live, posts = postsWith { FakeSpiralAppPostReader(absorbResult = { Result.failure(IllegalStateException("boom")) }) })
        sut.acquire(p1, "en")
        runCurrent()
        val heard = mutableListOf<String>()
        backgroundScope.launch { sut.actions.collect { heard += it } }
        runCurrent()
        live.emit(listOf(event("action:a1:\$p1")))
        runCurrent()
        assertThat(sut.backOrRedacted(listOf("\$a1"))).isEmpty()
        assertThat(heard).isEmpty()
    }

    @Test
    fun `an action a read of its post brought in is back too, and heard, oldest first`() = runTest {
        relations = listOf(relation("\$r2", ts = 2), relation("\$r1", ts = 1))
        val sut = feed(MutableSharedFlow())
        val heard = mutableListOf<String>()
        backgroundScope.launch { sut.actions.collect { heard += it } }
        runCurrent()
        sut.acquire(p1, "en").refresh()
        runCurrent()
        assertThat(sut.backOrRedacted(listOf("\$r1", "\$r2", "\$r3"))).containsExactly("\$r1", "\$r2")
        assertThat(heard).containsExactly("\$r1", "\$r2").inOrder()
    }

    @Test
    fun `a read whose fold failed to take it brings nothing back`() = runTest {
        relations = listOf(relation("\$r1", ts = 1))
        val sut = feed(MutableSharedFlow(), posts = postsWith { FakeSpiralAppPostReader(absorbResult = { Result.failure(IllegalStateException("boom")) }) })
        sut.acquire(p1, "en").refresh()
        runCurrent()
        assertThat(sut.backOrRedacted(listOf("\$r1"))).isEmpty()
    }

    @Test
    fun `only the last MAX_ROUTED_ACTIONS actions are kept as back, one heard again the newest`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        sut.acquire(p1, "en")
        runCurrent()
        val max = DefaultSpiralPostFeed.MAX_ROUTED_ACTIONS
        live.emit((0..max).map { event("action:a$it:\$p1") })
        runCurrent()
        assertThat(sut.backOrRedacted(listOf("\$a0", "\$a1", "\$a$max"))).containsExactly("\$a1", "\$a$max")
        live.emit(listOf(event("action:a1:\$p1")))
        live.emit(listOf(event("action:new:\$p1")))
        runCurrent()
        assertThat(sut.backOrRedacted(listOf("\$a1", "\$a2", "\$new"))).containsExactly("\$a1", "\$new")
    }

    @Test
    fun `an action a read brings in again, heard live before, is neither heard again nor made newer`() = runTest {
        val live = MutableSharedFlow<List<SpiralObservedEvent>>()
        val sut = feed(live)
        val reader = sut.acquire(p1, "en")
        runCurrent()
        val heard = mutableListOf<String>()
        backgroundScope.launch { sut.actions.collect { heard += it } }
        runCurrent()
        val max = DefaultSpiralPostFeed.MAX_ROUTED_ACTIONS
        live.emit((1..max).map { event("action:a$it:\$p1") })
        runCurrent()
        heard.clear()
        // A read of the post brings the oldest in again: already kept, so it stays the oldest
        relations = listOf(relation("\$a1", ts = 1))
        reader.refresh()
        runCurrent()
        assertThat(heard).isEmpty()
        live.emit(listOf(event("action:new:\$p1")))
        runCurrent()
        assertThat(sut.backOrRedacted(listOf("\$a1", "\$a2"))).containsExactly("\$a2")
    }

    private fun relation(eventId: String, ts: Long) =
        """{"type":"$SPIRAL_ACTION_EVENT_TYPE","event_id":"$eventId","origin_server_ts":$ts,"content":{}}"""

    /** The person asks for the post: a read, as the schedule answers, run before this returns. */
    private suspend fun DefaultSpiralPostReader.refresh() {
        personAsked()
        delay(1)
    }
}
