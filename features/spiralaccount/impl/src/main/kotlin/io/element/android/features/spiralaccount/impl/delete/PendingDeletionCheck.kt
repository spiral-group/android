/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.logout.api.BeforeSignOut
import io.element.android.features.spiralaccount.api.PendingAccountDeletions
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientMemory
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The first wait after an unclear check, doubled each time up to [PENDING_CHECK_MAX_WAIT]. */
internal val PENDING_CHECK_FIRST_WAIT: Duration = 5.seconds
internal val PENDING_CHECK_MAX_WAIT: Duration = 5.minutes

/**
 * A deletion this device started had no answer before the app was stopped (A16-5). Credentials that still work mean it didn't happen:
 * the mark goes and the session stays. When they are dead, the SDK ends the session and its page says it is a deletion. Until one or
 * the other, the check is asked again, less and less often, for as long as the session runs, so that a mark never outlives its
 * deletion and makes a later, ordinary end of the session read as one.
 *
 * Once per Matrix client: the first question goes at once on every launch, and a recreated activity's session graph, which makes this
 * check anew, goes on with the waits instead of asking at once and starting them over ([PendingDeletionCheckMemory]).
 */
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class PendingDeletionCheck(
    private val pendingDeletions: PendingAccountDeletions,
    private val matrixClient: MatrixClient,
    private val client: AgentPlatformClient,
    memory: PendingDeletionCheckMemory,
    private val timeSource: TimeSource.WithComparableMarks,
) : SpiralSessionTask {
    @Inject
    constructor(
        pendingDeletions: PendingAccountDeletions,
        matrixClient: MatrixClient,
        client: AgentPlatformClient,
        memory: PendingDeletionCheckMemory,
    ) : this(pendingDeletions, matrixClient, client, memory, TimeSource.Monotonic)

    /** The client's: the questions' waits go on from one session graph's check to the next ([ClientDeletionCheck]). */
    private val check = memory.of(matrixClient)

    override suspend fun run() {
        val userId = matrixClient.sessionId.value
        // The mark found at the start: a deletion started meanwhile marks anew, and its mark is its own to settle
        val mark = pendingDeletions.pendingMark(userId) ?: return
        while (true) {
            // The lock is taken only to read and move the schedule, never across a wait or a question: a check of another graph over the
            // client, alive at the same time, waits beside this one, and whichever finds the question due first asks it
            val turn = when (val next = check.running.withLock { turnFor(mark) }) {
                is Turn.Wait -> {
                    delay(next.untilDue)
                    continue
                }
                is Turn.Ask -> next
            }
            val claim = turn.claim
            if (pendingDeletions.pendingMark(userId) != mark) return
            val answer = try {
                client.me.getSignInMethods()
            } catch (e: CancellationException) {
                // Not asked after all (a graph made anew cancelled it): the next graph's check asks when this one would have
                withContext(NonCancellable) {
                    check.running.withLock { if (check.schedule === claim) check.schedule = turn.before }
                }
                throw e
            }
            when (answer) {
                is AgentPlatformResult.Success -> {
                    Timber.i("A deletion that had no answer didn't happen: the session stays")
                    pendingDeletions.clearMark(userId, mark)
                    check.running.withLock { check.schedule = null }
                    return
                }
                is AgentPlatformResult.Failure -> Timber.w("A deletion that had no answer is still unclear: ${answer.error.message}")
            }
            // The wait counts from the answer
            check.running.withLock {
                if (check.schedule === claim) check.schedule = claim.from(timeSource.markNow())
            }
        }
    }

    private sealed interface Turn {
        data class Wait(val untilDue: Duration) : Turn

        /** The question is this check's: [claim] is the schedule after it, which no other check asks before; [before] the one it replaced. */
        data class Ask(val claim: ClientDeletionCheck.Schedule, val before: ClientDeletionCheck.Schedule) : Turn
    }

    /** Under [ClientDeletionCheck.running]. */
    private fun turnFor(mark: String): Turn {
        // An earlier graph's check over this client asked already: the next question is due when it said, not now
        val schedule = check.schedule?.takeIf { it.mark == mark }
            ?: ClientDeletionCheck.Schedule(mark, nextCheckAt = timeSource.markNow(), waitAfter = PENDING_CHECK_FIRST_WAIT)
        val untilDue = -schedule.nextCheckAt.elapsedNow()
        if (untilDue.isPositive()) {
            check.schedule = schedule
            return Turn.Wait(untilDue)
        }
        val claim = ClientDeletionCheck.Schedule(
            mark = mark,
            nextCheckAt = timeSource.markNow() + schedule.waitAfter,
            waitAfter = (schedule.waitAfter * 2).coerceAtMost(PENDING_CHECK_MAX_WAIT),
            waitBefore = schedule.waitAfter,
        )
        check.schedule = claim
        return Turn.Ask(claim, before = schedule)
    }
}

/** One client's check, beyond the session graphs made over it. */
class ClientDeletionCheck {
    /** When the next question is due for [mark] ([waitBefore] after the last answer), and how long the wait after it is. */
    class Schedule(val mark: String, val nextCheckAt: ComparableTimeMark, val waitAfter: Duration, val waitBefore: Duration = Duration.ZERO) {
        /** The same wait, counted from [answeredAt]. */
        fun from(answeredAt: ComparableTimeMark) = Schedule(mark, answeredAt + waitBefore, waitAfter, waitBefore)
    }

    /** Over [schedule], whichever graph's check reads it; never held across a wait or a question. */
    val running = Mutex()

    /** `null`: nothing asked during this client's life. Under [running]. */
    var schedule: Schedule? = null
}

/**
 * Each client's [ClientDeletionCheck] ([PerClientMemory]): a recreated activity's new session graph goes on with the questions' waits
 * instead of asking at once and starting them over, and a new client, a launch, asks at once.
 */
@SingleIn(AppScope::class)
@Inject
class PendingDeletionCheckMemory : PerClientMemory<ClientDeletionCheck>(::ClientDeletionCheck)

/** A sign-out the person asked for: the session's credentials work, so a mark left by an earlier deletion is stale. */
@ContributesIntoSet(SessionScope::class, binding = binding<BeforeSignOut>())
class ClearStaleDeletionMark(
    private val pendingDeletions: PendingAccountDeletions,
    private val matrixClient: MatrixClient,
) : BeforeSignOut {
    override suspend fun run() {
        pendingDeletions.clear(matrixClient.sessionId.value)
    }
}
