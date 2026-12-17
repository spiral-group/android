/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.ApprovalDecisionsFactory
import io.element.android.libraries.agents.api.ApprovalsDeciding
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.SettledMessage
import io.element.android.libraries.agents.api.SettledOutcome
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralpush.api.NotificationDecision
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The decisions of a session, for a run outside its screens; `null` when its client isn't there in time, or isn't its own. */
fun interface ApprovalActionClients {
    suspend fun decisions(sessionId: SessionId): ApprovalDecisions?
}

@ContributesBinding(AppScope::class)
class DefaultApprovalActionClients(
    private val matrixClientProvider: MatrixClientProvider,
    private val decisionsFactory: ApprovalDecisionsFactory,
) : ApprovalActionClients {
    override suspend fun decisions(sessionId: SessionId): ApprovalDecisions? {
        // A cold start from the background restores the session first (inferred budget; iOS waits 5 s)
        val client = withTimeoutOrNull(CLIENT_WAIT) { matrixClientProvider.getOrRestore(sessionId).getOrNull() } ?: return null
        // No other account's token decides this card
        if (client.sessionId != sessionId) return null
        return decisionsFactory.create(client)
    }

    companion object {
        val CLIENT_WAIT = 20.seconds
    }
}

/** Runs the taps on approvals' notifications: the work's run of one, and the foreground's report of those no run holds. */
interface ApprovalActionRunner {
    /** The cards a run holds now, by [claimKey]. Process-local: the work runs in the app's one process. */
    val running: StateFlow<Set<String>>

    /** The work's run of [approvalId]'s tap. A newer tap that came while it ran is run after it. */
    suspend fun run(sessionId: SessionId, approvalId: String)

    /** Every tap no run holds, as [reportOne]. */
    suspend fun report()

    /**
     * A tap no run holds: one sending has its card read and is settled, kept for a later look, or dropped; one waiting is run again,
     * or, past the run's limit, said to have failed (a process killed before its work was asked for, an enqueue that failed). Sends
     * nothing itself; does nothing while a run holds it.
     */
    suspend fun reportOne(sessionId: SessionId, approvalId: String)
}

/** What [ApprovalActionRunner.running] holds for a card. */
fun claimKey(sessionId: SessionId, approvalId: String) = "${sessionId.value}|${approvalId.approvalKey()}"

/**
 * Sends a tapped decision once and tells the person what came of it (W5 § 11.2–11.4), or, for one whose answer was lost, reads the card
 * and tells them that (AD49: a decision that failed is never sent later; trying again is the person's own tap on the card).
 *
 * The server's word decides what is said: an answer that doesn't say whether the decision was recorded is followed by one read of the
 * card, never by a second request. One run per card at a time in the process, whoever asks: the work, a rerun of a killed one, the
 * foreground's report, the card. Nothing is said to an account that is gone.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultApprovalActionRunner(
    private val store: ApprovalActionStore,
    private val shade: ApprovalActionShade,
    private val clients: ApprovalActionClients,
    private val work: ApprovalActionWork,
    private val deciding: ApprovalsDeciding,
    private val sessionStore: SessionStore,
    private val systemClock: SystemClock,
) : ApprovalActionRunner {
    // In this process only: WorkManager runs the work in the app's one process, where the card and the report are too
    private val claims = MutableStateFlow<Set<String>>(emptySet())

    override val running: StateFlow<Set<String>> = claims.asStateFlow()

    override suspend fun run(sessionId: SessionId, approvalId: String) {
        val key = claimKey(sessionId, approvalId)
        if (!claim(key)) {
            Timber.tag(TAG).i("Approval $approvalId is run already")
            return
        }
        try {
            while (true) {
                val entry = store.get(sessionId, approvalId) ?: return
                when (entry.state) {
                    // A run killed during its request, or its kept answer: the card is read, nothing is sent before
                    ApprovalActionEntry.State.Sending -> return settle(entry, isReport = false)
                    ApprovalActionEntry.State.Waiting -> if (!send(entry)) return
                }
            }
        } finally {
            release(key)
        }
    }

    override suspend fun report() {
        // One after another: only a card whose request is still on its way in this process makes its settle wait (up to
        // [IN_FLIGHT_WAIT]), which is rare, and a report is never in a hurry: it is the foreground's look at what was left behind
        for (entry in store.all()) reportOne(entry.sessionId, entry.approvalId)
    }

    override suspend fun reportOne(sessionId: SessionId, approvalId: String) {
        val seen = store.get(sessionId, approvalId) ?: return
        if (seen.state == ApprovalActionEntry.State.Waiting && !isOlderThan(seen, RUN_AGE_LIMIT)) {
            // Not claimed: a run asked for now (or already on its way) must find the card free
            return runAgain(seen)
        }
        val key = claimKey(sessionId, approvalId)
        if (!claim(key)) return
        try {
            // Read under the claim: the run that held it may have answered it meanwhile
            val entry = store.get(sessionId, approvalId) ?: return
            when (entry.state) {
                ApprovalActionEntry.State.Sending -> settle(entry, isReport = true)
                ApprovalActionEntry.State.Waiting -> if (isOlderThan(entry, RUN_AGE_LIMIT)) {
                    Timber.tag(TAG).w("Approval $approvalId's tap was never run")
                    finish(entry, ApprovalNotice.Failed)
                } else {
                    runAgain(entry)
                }
            }
        } finally {
            release(key)
        }
    }

    /**
     * A waiting tap whose work was never asked for, or was lost: asked again, KEEP leaving one already there. Only for the account that
     * tapped, still signed in: a tap written as it signed out is never sent for it when it signs in again.
     */
    private suspend fun runAgain(entry: ApprovalActionEntry) {
        if (!isSignedIn(entry.sessionId)) {
            Timber.tag(TAG).i("Approval ${entry.approvalId}'s tap is of an account gone: dropped")
            store.removeTap(entry)
            return
        }
        work.enqueue(entry.sessionId, entry.approvalId)
    }

    /** Answers whether a newer waiting tap may be there for the loop. */
    private suspend fun send(waiting: ApprovalActionEntry): Boolean {
        val sessionId = waiting.sessionId
        val approvalId = waiting.approvalId
        if (isOlderThan(waiting, RUN_AGE_LIMIT)) {
            // Quota, load or Doze held it: an Approve long after the tap is not what was meant
            Timber.tag(TAG).w("Approval $approvalId's tap is too old to send")
            return finish(waiting, ApprovalNotice.Failed)
        }
        val decisions = clients.decisions(sessionId)
        if (decisions == null) {
            Timber.tag(TAG).w("Approval $approvalId: no client for its account in time, not sent")
            return finish(waiting, ApprovalNotice.Failed)
        }
        // The last look before the request: the card may have decided, or the session gone, meanwhile. A newer tap is the one sent
        val entry = store.markSending(sessionId, approvalId) ?: return true
        val outcome = decisions.decide(ApprovalId.of(approvalId), entry.decision.toDecision())
        Timber.tag(TAG).i("Approval $approvalId: ${outcome::class.simpleName}")
        return when (outcome) {
            is DecideOutcome.Recorded -> if (outcome.delivery == Delivery.SendFailed) {
                finish(entry, ApprovalNotice.SendFailed)
            } else {
                finishSilently(entry)
            }
            DecideOutcome.TargetBlocked -> finish(entry, ApprovalNotice.TargetBlocked)
            DecideOutcome.AgentPaused -> finish(entry, ApprovalNotice.AgentPaused)
            DecideOutcome.NotFound -> finish(entry, ApprovalNotice.NotFound)
            DecideOutcome.Unauthorized -> finish(entry, ApprovalNotice.AuthRequired)
            // The server's last word: a retry gets the same
            is DecideOutcome.Refused -> finish(entry, ApprovalNotice.Failed)
            is DecideOutcome.NotActed -> finish(entry, ApprovalNotice.Failed)
            // Another decision of this card is on its way in the process: it says for itself what came of it
            DecideOutcome.InFlight -> {
                store.removeTap(entry)
                true
            }
            // A 409 can be this very decision, recorded by an earlier answer that was lost: the card says (iOS defect 8 c)
            DecideOutcome.AlreadyDecided,
            is DecideOutcome.Unclear -> {
                settle(entry, isReport = false)
                false
            }
        }
    }

    /** W5 § 11.4 step 2: one read of the card. */
    private suspend fun settle(entry: ApprovalActionEntry, isReport: Boolean) {
        val id = ApprovalId.of(entry.approvalId)
        // A request of it still on its way in the session's scope (its run was stopped mid-request): the card would read as before it,
        // and the person would be told it failed. Its answer is waited for, a while; then it is kept for a later look
        val isQuiet = withTimeoutOrNull(IN_FLIGHT_WAIT) {
            while (deciding.isDeciding(id)) delay(IN_FLIGHT_POLL)
        } != null
        if (!isQuiet) {
            Timber.tag(TAG).i("Approval ${entry.approvalId} is still being decided")
            return keepOrDrop(entry)
        }
        val decisions = clients.decisions(entry.sessionId)
        val settled = decisions?.settle(id, entry.decision.toDecision(), entry.sessionId) ?: SettledOutcome.NoAnswer
        Timber.tag(TAG).i("Approval ${entry.approvalId} settled: ${settled::class.simpleName}")
        when (settled) {
            SettledOutcome.StillPending -> finish(entry, ApprovalNotice.Failed)
            is SettledOutcome.DoneAsDecided -> if (settled.message == SettledMessage.NotSent) {
                finish(entry, ApprovalNotice.SendFailed)
            } else {
                // Sent, nothing to send, or a word this build can't read: the decision stands as tapped
                finishSilently(entry)
            }
            // Decided as tapped; what came of its message is for a later look, once the platform knows (iOS `keepOrDrop`)
            SettledOutcome.StillSending -> keepOrDrop(entry)
            SettledOutcome.ClosedOtherwise -> finish(entry, ApprovalNotice.Closed)
            SettledOutcome.NotFound -> finish(entry, ApprovalNotice.NotFound)
            // Neither answer came: at the tap's run the person hears it may not have gone; a report keeps trying, silently
            SettledOutcome.NoAnswer -> if (isReport) keepOrDrop(entry) else finish(entry, ApprovalNotice.Unconfirmed)
        }
    }

    private suspend fun keepOrDrop(entry: ApprovalActionEntry) {
        when {
            !isSignedIn(entry.sessionId) -> store.removeTap(entry)
            isOlderThan(entry, KEPT_LIFETIME) -> {
                // The person has long since opened the card
                Timber.tag(TAG).i("Approval ${entry.approvalId}'s unsettled tap is older than a day, dropped")
                store.removeTap(entry)
            }
            else -> Timber.tag(TAG).i("Approval ${entry.approvalId} not settled yet, kept for a later look")
        }
    }

    /** The tap is answered: it goes, and [notice] is said, unless its account is gone. */
    private suspend fun finish(entry: ApprovalActionEntry, notice: ApprovalNotice): Boolean {
        store.removeTap(entry)
        if (isSignedIn(entry.sessionId)) {
            shade.post(entry.sessionId, entry.approvalId, notice)
        } else {
            Timber.tag(TAG).i("Approval ${entry.approvalId}'s account is gone: nothing is said")
        }
        return true
    }

    private suspend fun finishSilently(entry: ApprovalActionEntry): Boolean {
        store.removeTap(entry)
        shade.clearNotice(entry.sessionId, entry.approvalId)
        return true
    }

    private suspend fun isSignedIn(sessionId: SessionId): Boolean = sessionStore.getSession(sessionId.value) != null

    private fun isOlderThan(entry: ApprovalActionEntry, age: Duration): Boolean = systemClock.epochMillis() - entry.tappedAt > age.inWholeMilliseconds

    private fun claim(key: String): Boolean {
        while (true) {
            val held = claims.value
            if (key in held) return false
            if (claims.compareAndSet(held, held + key)) return true
        }
    }

    private fun release(key: String) = claims.update { it - key }

    companion object {
        /** A run later than this after its tap sends nothing (W5 § 11.2). */
        val RUN_AGE_LIMIT = 10.minutes

        /** How long a tap whose answer isn't known is kept for the foreground's report (iOS `attemptLifetime`). */
        val KEPT_LIFETIME = 24.hours

        /** Longer than a decide's own bound (40 s), so that a request on its way ends first. */
        val IN_FLIGHT_WAIT = 45.seconds
        private val IN_FLIGHT_POLL = 500.milliseconds
    }
}

internal fun NotificationDecision.toDecision(): ApprovalDecision = when (this) {
    NotificationDecision.Approve -> ApprovalDecision.Approve
    NotificationDecision.Reject -> ApprovalDecision.Reject
}
