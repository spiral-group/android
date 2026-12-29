/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.polls

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.messages.impl.R
import io.element.android.features.poll.api.actions.EndPollAction
import io.element.android.features.poll.api.actions.SendPollResponseAction
import io.element.android.features.poll.api.spiral.SpiralCountedPoll
import io.element.android.features.poll.api.spiral.SpiralPendingPolls
import io.element.android.features.poll.api.spiral.SpiralPollSends
import io.element.android.features.spiralpost.api.SpiralDirectSendRefusals
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds

/**
 * [SpiralPollSends] (1.0.5, iOS `PollInteractionHandler` + `SpiralPendingPolls`): Element's poll actions, whose timeline sends directly now
 * and which count a vote or an end in analytics only once it went out, here one vote at a time per poll, with one try again after a
 * transient failure ([RETRY_DELAY]) while it is still wanted, and a verified user's refusal asked on the room's resolve sheet.
 *
 * The room's state ([SpiralPollRoom]) is the room's, not this screen's: the timeline and the polls list share it, so a vote from one waits
 * for a vote of the same poll from the other, and one end at a time goes from either. Each goes through the room's live timeline.
 *
 * A vote or an end cancelled on its way (the session ending) takes its choice back and ends there: nothing shown waits for it.
 */
@ContributesBinding(RoomScope::class)
class DefaultSpiralPollSends(
    private val room: JoinedRoom,
    byRoom: SpiralPollSendsByRoom,
    private val sheet: SpiralSendRefusalSheet,
    private val refusals: SpiralDirectSendRefusals,
    private val sendPollResponseAction: SendPollResponseAction,
    private val endPollAction: EndPollAction,
    private val snackbarDispatcher: SnackbarDispatcher,
) : SpiralPollSends {
    private val state = byRoom.of(room)

    override val pending: StateFlow<SpiralPendingPolls> = state.pending.asStateFlow()

    override suspend fun vote(pollStartId: EventId, answerIds: List<String>) {
        val token = state.tokens.incrementAndGet()
        state.pending.update { it.voting(pollStartId, answerIds, token) }
        // Only the person's latest vote of an open poll: landing later, an older one would replace the newer
        val isWanted = { state.pending.value.let { it.isLatest(pollStartId, token) && !it.hasEnded(pollStartId) } }
        // One send at a time: the vote before it may still land (the SDK retries a send on its own) after a newer one sent meanwhile. A vote
        // replaced while it waited for its turn is never sent
        val turn = state.turnOf(pollStartId)
        val result = try {
            sendDirectly(isWanted) {
                turn.withLock {
                    if (isWanted()) sendPollResponseAction.execute(room.liveTimeline, pollStartId, answerIds) else Result.failure(Superseded())
                }
            }
        } catch (e: CancellationException) {
            state.pending.update { it.dropped(pollStartId, token) }
            throw e
        }
        if (result.isSuccess) {
            state.pending.update { it.sent(pollStartId, token) }
        } else {
            state.pending.update { it.dropped(pollStartId, token) }
            tell("vote", result.exceptionOrNull())
        }
    }

    override suspend fun end(pollStartId: EventId) {
        // An end already on its way, from any screen of the room: the poll keeps the first anyway
        while (true) {
            val now = state.pending.value
            val ending = now.ending(pollStartId) ?: return
            if (state.pending.compareAndSet(now, ending)) break
        }
        val result = try {
            sendDirectly({ !state.pending.value.hasEnded(pollStartId) }) { endPollAction.execute(room.liveTimeline, pollStartId) }
        } catch (e: CancellationException) {
            state.pending.update { it.endDropped(pollStartId) }
            throw e
        }
        // Sent: on its way until the poll shows it ended
        if (result.isFailure) {
            state.pending.update { it.endDropped(pollStartId) }
            tell("end", result.exceptionOrNull())
        }
    }

    override fun settle(counted: Map<EventId, SpiralCountedPoll>) {
        state.pending.update { it.settled(counted) }
    }

    /**
     * [attempt] through the room's resolve sheet, and once more [RETRY_DELAY] after a transient failure. A send no longer [isWanted] isn't
     * made, nor tried again; one that failed then is [Superseded]: what failed doesn't matter any more.
     */
    private suspend fun sendDirectly(isWanted: () -> Boolean, attempt: suspend () -> Result<Unit>): Result<Unit> {
        val once = suspend { refusals.send(room, sheet) { if (isWanted()) attempt() else Result.failure(Superseded()) } }
        val first = once()
        if (first.isSuccess) return first
        if (!isWanted()) return Result.failure(Superseded())
        if (first.exceptionOrNull() !is SpiralDirectSendException.Transient) return first
        delay(RETRY_DELAY)
        val second = once()
        return if (second.isSuccess || isWanted()) second else Result.failure(Superseded())
    }

    /** A [failure] the person is told about, in the toast; logged by its kind only, never who or the SDK's text. */
    private fun tell(what: String, failure: Throwable?) {
        if (failure == null || failure is Superseded || failure is SpiralSendNotNowException) return
        Timber.w("A poll's %s was not sent: %s", what, (failure as? SpiralDirectSendException)?.logDescription ?: failure.javaClass.simpleName)
        val message = if (failure is SpiralDirectSendException.CrossVerificationRequired) {
            R.string.error_sending_failure_sending_from_unverified_device
        } else {
            CommonStrings.error_unknown
        }
        snackbarDispatcher.post(SnackbarMessage(message))
    }

    /** A newer vote replaced this one, or the poll ended: nothing to tell. */
    private class Superseded : Exception("Superseded")

    companion object {
        /** As iOS: a dropped network often comes back within it. */
        val RETRY_DELAY = 2.seconds
    }
}

/** A room's polls as the person acted on them: what its polls don't count yet, a token per vote, one turn per poll. */
class SpiralPollRoom {
    internal val pending = MutableStateFlow(SpiralPendingPolls())
    internal val tokens = AtomicLong()
    private val turns = HashMap<EventId, Mutex>()

    @Synchronized
    internal fun turnOf(pollStartId: EventId): Mutex = turns.getOrPut(pollStartId) { Mutex() }
}

/**
 * Each open room's [SpiralPollRoom], kept with the room rather than with its graph, as the resolve sheet's is (`SpiralRefusalPromptsByRoom`):
 * a font-size or language change makes the room's graph again while a vote is on its way. A room closed and gone takes its polls with it.
 */
@SingleIn(AppScope::class)
@Inject
class SpiralPollSendsByRoom {
    private val byRoom = WeakHashMap<BaseRoom, SpiralPollRoom>()

    @Synchronized
    fun of(room: BaseRoom): SpiralPollRoom = byRoom.getOrPut(room) { SpiralPollRoom() }
}
