/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.feed

import io.element.android.features.spiralpost.api.SpiralPostReader
import io.element.android.features.spiralpost.api.SpiralPostVerdict
import io.element.android.libraries.core.extensions.flatMap
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostReader
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadVerdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import timber.log.Timber
import kotlin.math.ceil
import kotlin.time.Duration.Companion.seconds

/**
 * One post's reader I/O over the SDK's fold (W9 § 6.9, I2 handoff § 2): the relations read, the live feed, and the one timer the SDK's
 * schedule asks for.
 *
 * - When to read is the SDK's (`nextRead`, W9 § 6.9; the operator 2026-12-07, «Як Android + запит людини»): this tells it what happened —
 *   shown, hidden, the feed's refresh, live events absorbed, the person's request, a read's end, the timer — and does what it answers:
 *   read now, wake at a time, or nothing. Its answers are acted on one at a time, in order; no number about when to read is the app's.
 * - Every absorb, snapshot and publish holds [folding], so what is published is the fold of everything absorbed so far: the newest wins,
 *   and a live move heard while a read is on the network is in the read's verdict. The network read itself holds nothing.
 * - A failed read says [SpiralPostVerdict.Failed] while the SDK's verdict is that every read failed; after a success the last verdict
 *   stands. Live events are absorbed always, but published only once a read has succeeded.
 * - How fresh a read stands is the feed's ([readIfStale]): [READ_STAYS_FRESH] while the feed stays live, until [markStale].
 *
 * @param postEventId the post.
 * @param events where its relations are read.
 * @property fold the SDK's fold and schedule, for a live session's writes too; the feed closes it.
 * @param language the reader's, for the summary's line.
 * @param scope where reads and the timer run.
 * @param nowMillis the monotonic clock the schedule and a read's freshness are measured on, one for the reader's whole life.
 * @param isFeedLive whether the room's subscription has delivered since it last failed.
 * @param onReadBack told the ids of the actions a read gave the fold, oldest first, once the fold took them and outside [folding]: a
 *   write on its way is back when its event is, whether the live feed carried it or only a read did (a limited sync).
 */
class DefaultSpiralPostReader(
    private val postEventId: EventId,
    private val events: SpiralRoomEvents,
    val fold: SpiralAppPostReader,
    language: String,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long,
    private val isFeedLive: () -> Boolean,
    private val onReadBack: suspend (List<String>) -> Unit = {},
) : SpiralPostReader {
    private val mutableVerdict = MutableStateFlow<SpiralPostVerdict>(SpiralPostVerdict.NotRead)
    override val verdict: StateFlow<SpiralPostVerdict> = mutableVerdict.asStateFlow()

    /** When a read last succeeded, on [nowMillis]; none since [markStale]. */
    @Volatile
    private var lastReadAt: Long? = null

    private val folding = Mutex()

    // The schedule's answers, acted on one at a time; the timer and the read are written under it
    private val scheduling = Mutex()
    private var wake: Job? = null
    private var reading: Job? = null

    @Volatile
    private var isClosed = false

    @Volatile
    private var language = language

    /** Someone sees the post now: a card, the viewer, or the person writing to it. The feed tells it. */
    suspend fun show(): Unit = tell(SpiralReadEvent.Shown)

    /** Nobody sees the post any more. The feed tells it. */
    suspend fun hide(): Unit = tell(SpiralReadEvent.Hidden)

    /** The person asked for the post: it opened full screen, a write was refused because it isn't read, or Retry. */
    fun personAsked() {
        scope.launch { tell(SpiralReadEvent.PersonAsked) }
    }

    /**
     * Events of this post from the room's feed, told to the schedule once the fold took them. Whether it took them: one that failed
     * holds none of them.
     */
    suspend fun absorbLive(rawEvents: List<String>): Boolean {
        val isTaken = folding.withLock {
            val changed = fold.absorb(rawEvents).getOrElse {
                Timber.w("A post's fold failed on live events: ${it.javaClass.simpleName}")
                return@withLock false
            }
            // Nothing heard live is a verdict before a read has succeeded: it is kept for the read's
            if (changed && verdict.value is SpiralPostVerdict.Read) {
                fold.snapshot(language)
                    .onSuccess { mutableVerdict.value = SpiralPostVerdict.Read(it) }
                    .onFailure { Timber.w("A post's fold failed: ${it.javaClass.simpleName}") }
            }
            true
        }
        if (isTaken) tell(SpiralReadEvent.LiveAbsorbed)
        return isTaken
    }

    /** Asks for a refresh, unless a read succeeded in the last [READ_STAYS_FRESH] and the feed has been live since. */
    fun readIfStale() {
        val last = lastReadAt
        if (last != null && nowMillis() - last < READ_STAYS_FRESH.inWholeMilliseconds && isFeedLive()) return
        scope.launch { tell(SpiralReadEvent.RefreshRequested) }
    }

    /** The feed may have missed something, as after time in the background: the next [readIfStale] asks. */
    fun markStale() {
        lastReadAt = null
    }

    /** The app's language now; a new one draws the summary's line again. */
    suspend fun setLanguage(newLanguage: String) {
        if (newLanguage == language) return
        language = newLanguage
        folding.withLock {
            if (verdict.value !is SpiralPostVerdict.Read) return@withLock
            fold.snapshot(newLanguage).onSuccess { mutableVerdict.value = SpiralPostVerdict.Read(it) }
        }
    }

    /** Tells the schedule [event] and does what it answers. */
    private suspend fun tell(event: SpiralReadEvent): Unit = scheduling.withLock {
        if (isClosed) return@withLock
        val action = fold.nextRead(nowSeconds(), event).getOrElse {
            // The schedule can't be asked: nothing is read until the next event asks again, and a card says what it knew
            Timber.w("A post's read schedule failed: ${it.javaClass.simpleName}")
            return@withLock
        }
        wake?.cancel()
        wake = null
        when (action) {
            SpiralReadAction.ReadNow -> reading = scope.launch { read() }
            is SpiralReadAction.WakeAt -> {
                val waitMillis = ceil((action.atSeconds - nowSeconds()) * 1000).toLong().coerceAtLeast(0)
                // Due is told outside the timer, so a newer answer that cancels this timer never cuts it short; an early Due changes nothing
                wake = scope.launch {
                    delay(waitMillis)
                    scope.launch { tell(SpiralReadEvent.Due) }
                }
            }
            SpiralReadAction.Idle -> Unit
        }
    }

    /**
     * The one read the schedule asked for, and its end told back to it whatever ends it: a read cut short or one whose handing back
     * threw is a failed one, or the schedule would wait for it forever.
     */
    private suspend fun read() {
        val before = (verdict.value as? SpiralPostVerdict.Read)?.snapshot
        var isRead = false
        try {
            isRead = readOnce(before)
        } finally {
            withContext(NonCancellable) {
                tell(if (isRead) SpiralReadEvent.ReadSucceeded else SpiralReadEvent.ReadFailed)
                if (!isRead && fold.readVerdict().getOrNull() == SpiralReadVerdict.Failed && verdict.value !is SpiralPostVerdict.Read) {
                    mutableVerdict.value = SpiralPostVerdict.Failed
                }
            }
        }
    }

    /**
     * One relations read; whether it succeeded. Its verdict is marked `catchUp` only when it recovered history against [before]: an
     * action not held then, or a hole that shrank (a redaction explaining part of it). On a post whose hole never closes, every live action
     * sends the reader back here and the read finds nothing older: that verdict stays unmarked, or the post would never play a move again.
     */
    private suspend fun readOnce(before: SpiralAppPostSnapshot?): Boolean {
        val read = events.loadOrFetchEventWithRelations(postEventId, SpiralRelationType.REFERENCE).getOrElse {
            Timber.w("Couldn't read a post's actions: ${it.javaClass.simpleName}")
            return false
        }
        var isTaken = false
        val isRead = folding.withLock {
            val absorbed = fold.absorb(listOf(read.eventJson) + read.relationsJson)
            isTaken = absorbed.isSuccess
            absorbed.flatMap { fold.snapshot(language) }.fold(
                onSuccess = {
                    mutableVerdict.value = SpiralPostVerdict.Read(it, catchUp = recovered(before, it))
                    lastReadAt = nowMillis()
                    true
                },
                onFailure = {
                    Timber.w("A post's fold failed on a read: ${it.javaClass.simpleName}")
                    false
                },
            )
        }
        if (isTaken) onReadBack(actionIds(read.relationsJson))
        return isRead
    }

    /** The ids of the actions among [relationsJson], oldest first (the read gives them in no useful order). */
    private fun actionIds(relationsJson: List<String>): List<String> = relationsJson.mapNotNull { raw ->
        val event = runCatchingExceptions { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@mapNotNull null
        if ((event["type"] as? JsonPrimitive)?.contentOrNull != SPIRAL_ACTION_EVENT_TYPE) return@mapNotNull null
        val id = (event["event_id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        ((event["origin_server_ts"] as? JsonPrimitive)?.longOrNull ?: 0L) to id
    }.sortedBy { it.first }.map { it.second }

    private fun nowSeconds(): Double = nowMillis() / 1000.0

    /** Closes the fold: the reader isn't used after. */
    suspend fun close() {
        scheduling.withLock {
            isClosed = true
            wake?.cancel()
            reading?.cancel()
        }
        fold.close()
    }

    private fun recovered(before: SpiralAppPostSnapshot?, after: SpiralAppPostSnapshot): Boolean =
        before == null || after.knownCount > before.knownCount || after.missingSeqs.size < before.missingSeqs.size

    companion object {
        /** The feed's: how long a read in full stands while the feed stays live (W9 § 6.9 leaves it to the feed). */
        val READ_STAYS_FRESH = 60.seconds
    }
}
