/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.feed

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostVerdict
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPostReader
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSnapshot
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * W9 § 6.9 and the I2 handoff § 2: the reader's I/O, over a fold that answers what each test scripts. When to read is the SDK's schedule
 * (its vectors run through the FFI in the device tests); here the reader tells it what happened and does what it answers.
 */
class DefaultSpiralPostReaderTest {
    private val post = EventId("\$post")
    private val relations = SpiralEventWithRelations(eventJson = "post", relationsJson = listOf("a1", "a2"))
    private var feedIsLive = true

    private class Script(snapshots: List<SpiralAppPostSnapshot>) {
        private val left = ArrayDeque(snapshots)
        var reads = 0
        fun next(): SpiralAppPostSnapshot = if (left.size > 1) left.removeFirst() else left.first()
    }

    /** A schedule that reads when the person asks or the feed refreshes, and for nothing else. */
    private val readWhenAsked: (Double, SpiralReadEvent) -> Result<SpiralReadAction> = { _, event ->
        Result.success(
            when (event) {
                SpiralReadEvent.PersonAsked, SpiralReadEvent.RefreshRequested -> SpiralReadAction.ReadNow
                else -> SpiralReadAction.Idle
            }
        )
    }

    private fun TestScope.reader(
        script: Script,
        read: suspend () -> Result<SpiralEventWithRelations> = { Result.success(relations) },
        schedule: ((Double, SpiralReadEvent) -> Result<SpiralReadAction>)? = readWhenAsked,
        fold: FakeSpiralAppPostReader = FakeSpiralAppPostReader(snapshotResult = { Result.success(script.next()) }, nextReadResult = schedule),
        scope: CoroutineScope = backgroundScope,
        onReadBack: suspend (List<String>) -> Unit = {},
    ) = DefaultSpiralPostReader(
        postEventId = post,
        events = SuspendingEvents(script, read),
        fold = fold,
        language = "uk",
        scope = scope,
        nowMillis = { testScheduler.currentTime },
        isFeedLive = { feedIsLive },
        onReadBack = onReadBack,
    ) to fold

    /** The fold of a fake that counts what it holds: every distinct event absorbed is one known action. */
    private fun countingFold(): FakeSpiralAppPostReader {
        val held = mutableSetOf<String>()
        return FakeSpiralAppPostReader(
            absorbResult = { events -> Result.success(held.addAll(events)) },
            snapshotResult = { Result.success(aSpiralAppPostSnapshot(knownCount = held.size)) },
            nextReadResult = readWhenAsked,
        )
    }

    private fun TestScope.ask(sut: DefaultSpiralPostReader) {
        sut.personAsked()
        runCurrent()
    }

    private val FakeSpiralAppPostReader.events get() = told.map { it.second }

    @Test
    fun `a read publishes the fold, the post and its relations absorbed`() = runTest {
        val ready = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary())
        val script = Script(listOf(ready))
        val (sut, fold) = reader(script)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.NotRead)
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(ready, catchUp = true))
        assertThat(fold.absorbed).containsExactly(listOf("post", "a1", "a2"))
        assertThat(script.reads).isEqualTo(1)
        assertThat(fold.events).containsExactly(SpiralReadEvent.PersonAsked, SpiralReadEvent.ReadSucceeded).inOrder()
    }

    @Test
    fun `a read whose handing back throws is still told to the schedule as over`() = runTest {
        val thrown = mutableListOf<Throwable>()
        val scope =
            CoroutineScope(
                backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]) + CoroutineExceptionHandler { _, e -> thrown += e }
            )
        val (sut, fold) = reader(Script(listOf(aSpiralAppPostSnapshot(knownCount = 2))), scope = scope, onReadBack = { error("the feed failed") })
        ask(sut)
        assertThat(thrown.single()).isInstanceOf(IllegalStateException::class.java)
        assertThat(fold.events).containsExactly(SpiralReadEvent.PersonAsked, SpiralReadEvent.ReadFailed).inOrder()
        scope.cancel()
    }

    @Test
    fun `a read cancelled on its way is told to the schedule as failed, and the cancellation still goes up`() = runTest {
        val hold = CompletableDeferred<Result<SpiralEventWithRelations>>()
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val (sut, fold) = reader(Script(listOf(aSpiralAppPostSnapshot(knownCount = 2))), read = { hold.await() }, scope = scope)
        ask(sut)
        scope.cancel()
        runCurrent()
        assertThat(fold.events).containsExactly(SpiralReadEvent.PersonAsked, SpiralReadEvent.ReadFailed).inOrder()
        // The read went no further: what arrives after is never folded
        hold.complete(Result.success(relations))
        runCurrent()
        assertThat(fold.absorbed).isEmpty()
        assertThat(sut.verdict.value).isNotInstanceOf(SpiralPostVerdict.Read::class.java)
    }

    @Test
    fun `the reader reads only when the schedule says so, and wakes when it asks, in seconds`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1)))
        val (sut, fold) = reader(script, schedule = { now, event ->
            Result.success(
                when (event) {
                    SpiralReadEvent.Shown -> SpiralReadAction.WakeAt(now + 2.5)
                    SpiralReadEvent.Due -> SpiralReadAction.ReadNow
                    else -> SpiralReadAction.Idle
                }
            )
        })
        advanceTimeBy(1_000)
        sut.show()
        advanceTimeBy(2_400)
        assertThat(script.reads).isEqualTo(0)
        advanceTimeBy(200)
        assertThat(script.reads).isEqualTo(1)
        assertThat(fold.told).containsExactly(
            1.0 to SpiralReadEvent.Shown,
            3.5 to SpiralReadEvent.Due,
            3.5 to SpiralReadEvent.ReadSucceeded,
        ).inOrder()
    }

    @Test
    fun `a newer answer replaces the timer, and a closed reader wakes for nothing`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1)))
        val (sut, fold) = reader(script, schedule = { now, event ->
            Result.success(if (event == SpiralReadEvent.Shown) SpiralReadAction.WakeAt(now + 5) else SpiralReadAction.Idle)
        })
        sut.show()
        sut.hide()
        advanceTimeBy(10_000)
        assertThat(fold.events).containsExactly(SpiralReadEvent.Shown, SpiralReadEvent.Hidden).inOrder()
        sut.show()
        sut.close()
        advanceTimeBy(10_000)
        assertThat(fold.events).doesNotContain(SpiralReadEvent.Due)
        assertThat(fold.isClosed).isTrue()
        assertThat(script.reads).isEqualTo(0)
    }

    @Test
    fun `a wake time already past is due at once`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1)))
        val (_, fold) = reader(script, schedule = { now, event ->
            Result.success(if (event == SpiralReadEvent.Shown) SpiralReadAction.WakeAt(now - 1) else SpiralReadAction.Idle)
        }).also { (sut, _) -> sut.show() }
        runCurrent()
        assertThat(fold.events).containsExactly(SpiralReadEvent.Shown, SpiralReadEvent.Due).inOrder()
    }

    @Test
    fun `a schedule that can't be asked reads nothing and breaks nothing`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1)))
        val (sut, _) = reader(script, schedule = { _, _ -> Result.failure(IllegalStateException("panic")) })
        sut.show()
        ask(sut)
        assertThat(script.reads).isEqualTo(0)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.NotRead)
    }

    @Test
    fun `live events the fold took are told to the schedule, ones it refused are not`() = runTest {
        var refuse = false
        val fold = FakeSpiralAppPostReader(
            absorbResult = { if (refuse) Result.failure(IllegalStateException("panic")) else Result.success(true) },
            nextReadResult = readWhenAsked,
        )
        val (sut, _) = reader(Script(listOf(aSpiralAppPostSnapshot())), fold = fold)
        assertThat(sut.absorbLive(listOf("move"))).isTrue()
        refuse = true
        assertThat(sut.absorbLive(listOf("bad"))).isFalse()
        assertThat(fold.events).containsExactly(SpiralReadEvent.LiveAbsorbed)
    }

    @Test
    fun `a failed read says Failed when the SDK's verdict is that every read failed`() = runTest {
        var fail = true
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1)))
        val (sut, fold) = reader(script, read = { if (fail) Result.failure(IllegalStateException("offline")) else Result.success(relations) })
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Failed)
        assertThat(fold.events.last()).isEqualTo(SpiralReadEvent.ReadFailed)
        fail = false
        ask(sut)
        assertThat(sut.verdict.value).isInstanceOf(SpiralPostVerdict.Read::class.java)
    }

    @Test
    fun `a failed read after a good one keeps the verdict`() = runTest {
        var fail = false
        val known = aSpiralAppPostSnapshot(knownCount = 2)
        val (sut, _) = reader(Script(listOf(known)), read = { if (fail) Result.failure(IllegalStateException("offline")) else Result.success(relations) })
        ask(sut)
        fail = true
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(known, catchUp = true))
    }

    @Test
    fun `a fold that fails is a failed read, never nothing there`() = runTest {
        val fold = FakeSpiralAppPostReader(absorbResult = { Result.failure(IllegalStateException("panic")) }, nextReadResult = readWhenAsked)
        val (sut, _) = reader(Script(listOf(aSpiralAppPostSnapshot())), fold = fold)
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Failed)
        assertThat(fold.events.last()).isEqualTo(SpiralReadEvent.ReadFailed)
    }

    @Test
    fun `a live move heard during the first read is in its verdict`() = runTest {
        val network = CompletableDeferred<Result<SpiralEventWithRelations>>()
        val (sut, _) = reader(Script(listOf(aSpiralAppPostSnapshot())), read = { network.await() }, fold = countingFold())
        ask(sut)
        sut.absorbLive(listOf("live move"))
        // Not a verdict before the read
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.NotRead)
        network.complete(Result.success(relations))
        runCurrent()
        // post, a1, a2 and the live move
        assertThat((sut.verdict.value as SpiralPostVerdict.Read).snapshot.knownCount).isEqualTo(4)
    }

    @Test
    fun `a read that ends after a live move never publishes an older fold`() = runTest {
        var network = CompletableDeferred(Result.success(relations))
        val (sut, _) = reader(Script(listOf(aSpiralAppPostSnapshot())), read = { network.await() }, fold = countingFold())
        ask(sut)
        val published = mutableListOf<Int>()
        backgroundScope.launch { sut.verdict.collect { published += (it as SpiralPostVerdict.Read).snapshot.knownCount } }
        network = CompletableDeferred()
        ask(sut)
        sut.absorbLive(listOf("m1"))
        sut.absorbLive(listOf("m2"))
        network.complete(Result.success(relations))
        runCurrent()
        assertThat(published).isInOrder()
        assertThat(published.last()).isEqualTo(5)
    }

    @Test
    fun `nothing heard live is published before a read has succeeded`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1, summary = aSpiralAppPostSummary())))
        val (sut, fold) = reader(script, read = { Result.failure(IllegalStateException("offline")) })
        sut.absorbLive(listOf("live"))
        runCurrent()
        assertThat(sut.verdict.value).isNotInstanceOf(SpiralPostVerdict.Read::class.java)
        // Kept all the same, for the read to come
        assertThat(fold.absorbed).contains(listOf("live"))
    }

    @Test
    fun `live events after a read are published`() = runTest {
        val ready = aSpiralAppPostSnapshot(knownCount = 1)
        val newer = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary(line = "Bob moved"))
        val (sut, _) = reader(Script(listOf(ready, newer)))
        ask(sut)
        sut.absorbLive(listOf("move"))
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(newer))
    }

    @Test
    fun `a new language draws the line again`() = runTest {
        val languages = mutableListOf<String>()
        val fold = FakeSpiralAppPostReader(
            snapshotResult = {
                languages += it
                Result.success(aSpiralAppPostSnapshot(knownCount = 1))
            },
            nextReadResult = readWhenAsked,
        )
        val (sut, _) = reader(Script(listOf(aSpiralAppPostSnapshot())), fold = fold)
        ask(sut)
        sut.setLanguage("en")
        assertThat(languages).containsExactly("uk", "en").inOrder()
    }

    @Test
    fun `a read stands as fresh for 60 s while the feed is live, and not after it was marked stale`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1)))
        val (sut, fold) = reader(script)
        ask(sut)
        fun refreshes() = fold.events.count { it == SpiralReadEvent.RefreshRequested }
        advanceTimeBy(DefaultSpiralPostReader.READ_STAYS_FRESH.inWholeMilliseconds - 1)
        sut.readIfStale()
        runCurrent()
        assertThat(refreshes()).isEqualTo(0)
        // The feed failed meanwhile: it may have missed something
        feedIsLive = false
        sut.readIfStale()
        runCurrent()
        assertThat(refreshes()).isEqualTo(1)
        feedIsLive = true
        sut.markStale()
        sut.readIfStale()
        runCurrent()
        assertThat(refreshes()).isEqualTo(2)
        advanceTimeBy(DefaultSpiralPostReader.READ_STAYS_FRESH.inWholeMilliseconds)
        sut.readIfStale()
        runCurrent()
        assertThat(refreshes()).isEqualTo(3)
        assertThat(script.reads).isEqualTo(4)
    }

    @Test
    fun `a first read is history, a live move heard after it is not`() = runTest {
        val script = Script(listOf(aSpiralAppPostSnapshot(knownCount = 1), aSpiralAppPostSnapshot(knownCount = 2)))
        val (sut, _) = reader(script)
        ask(sut)
        assertThat((sut.verdict.value as SpiralPostVerdict.Read).catchUp).isTrue()
        sut.absorbLive(listOf("move"))
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(aSpiralAppPostSnapshot(knownCount = 2), catchUp = false))
    }

    @Test
    fun `a re-read that recovers an action or shrinks the hole is history, one that finds nothing older is live`() = runTest {
        val holed = aSpiralAppPostSnapshot(knownCount = 2, missingSeqs = listOf(2, 3))
        val explained = aSpiralAppPostSnapshot(knownCount = 2, missingSeqs = listOf(3))
        val recovered = aSpiralAppPostSnapshot(knownCount = 3, missingSeqs = listOf(3))
        val script = Script(listOf(holed, holed, explained, explained, recovered))
        val (sut, _) = reader(script)
        ask(sut)
        // The hole never closed and the read found nothing older (a live action sent the reader back): not history
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(holed, catchUp = false))
        // A redaction explained part of the hole
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(explained, catchUp = true))
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(explained, catchUp = false))
        // An action this reader didn't hold
        ask(sut)
        assertThat(sut.verdict.value).isEqualTo(SpiralPostVerdict.Read(recovered, catchUp = true))
    }

    /** Events whose read the test decides, counted in the script. */
    private class SuspendingEvents(
        private val script: Script,
        private val read: suspend () -> Result<SpiralEventWithRelations>,
    ) : SpiralRoomEvents by FakeSpiralRoomEvents() {
        override suspend fun loadOrFetchEventWithRelations(
            eventId: EventId,
            relationType: SpiralRelationType?,
        ): Result<SpiralEventWithRelations> {
            assertThat(eventId).isEqualTo(EventId("\$post"))
            assertThat(relationType).isEqualTo(SpiralRelationType.REFERENCE)
            script.reads++
            return read()
        }
    }
}
