/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralpush.api.ApprovalActionQueue
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/** A decision of one card, as the session holds it. */
@Immutable
sealed interface DecisionRun {
    val decision: ApprovalDecision

    data class Sending(override val decision: ApprovalDecision) : DecisionRun

    /** Answered while a card of it was open: that card says what it means. [wasUnclear] of an answer before this one. */
    data class Answered(override val decision: ApprovalDecision, val outcome: DecideOutcome, val wasUnclear: Boolean) : DecisionRun
}

/**
 * The owner's decisions from the card, for the session rather than one card (implementation plan § 6): the card can be left while its
 * decision is on its way, and opened again. A card opened meanwhile shows it on its way and takes no tap; what follows the answer
 * (what waits and the activity read again) happens whether a card is open or not; an answer no card saw that the person must know of,
 * a decision recorded but not delivered, is kept for the hub to say ([undelivered]).
 */
@SingleIn(SessionScope::class)
@Inject
class ApprovalDecider(
    private val decisions: ApprovalDecisions,
    private val store: AgentsStore,
    private val actionQueue: ApprovalActionQueue,
    private val matrixClient: MatrixClient,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    private val runsState = MutableStateFlow<ImmutableMap<ApprovalId, DecisionRun>>(persistentMapOf())
    private val watchers = mutableMapOf<ApprovalId, Int>()
    private val unclear = mutableSetOf<ApprovalId>()
    private val lock = Any()

    val runs: StateFlow<ImmutableMap<ApprovalId, DecisionRun>> = runsState.asStateFlow()

    private val undeliveredState = MutableStateFlow<ImmutableSet<ApprovalId>>(persistentSetOf())

    /**
     * Decisions recorded but not delivered that no card showed. They are the session's: the hub says so and takes them, and they go
     * with the session rather than reach the app's snackbar, which outlives it.
     */
    val undelivered: StateFlow<ImmutableSet<ApprovalId>> = undeliveredState.asStateFlow()

    /** What [undelivered] holds, taken by whoever says it. */
    fun takeUndelivered(): Set<ApprovalId> {
        var taken: Set<ApprovalId> = emptySet()
        undeliveredState.update {
            taken = it
            persistentSetOf()
        }
        return taken
    }

    /** An answer of this session didn't say what became of a decision of this card. */
    fun wasUnclear(id: ApprovalId): Boolean = synchronized(lock) { id in unclear }

    /** A card of [id] is on screen until it closes what this returns. */
    fun watch(id: ApprovalId): AutoCloseable {
        synchronized(lock) { watchers[id] = (watchers[id] ?: 0) + 1 }
        var isClosed = false
        return AutoCloseable {
            if (isClosed) return@AutoCloseable
            isClosed = true
            val unseen = synchronized(lock) {
                val left = (watchers[id] ?: 1) - 1
                if (left == 0) watchers -= id else watchers[id] = left
                if (left == 0) takeAnswer(id) else null
            }
            unseen?.let { sayUnseen(it, id) }
        }
    }

    /** The card takes its answer; `null` when there is none. */
    fun takeAnswer(id: ApprovalId): DecisionRun.Answered? {
        var taken: DecisionRun.Answered? = null
        runsState.update { runs ->
            val run = runs[id] as? DecisionRun.Answered ?: return@update runs
            taken = run
            (runs - id).toImmutableMap()
        }
        return taken
    }

    /**
     * Sends [decision] once, unless one of this card is on its way already: then nothing is sent and this returns false. Never sent again
     * by itself.
     */
    fun decide(id: ApprovalId, agentId: AgentId, decision: ApprovalDecision): Boolean {
        var isStarted = false
        runsState.update { runs ->
            if (runs[id] is DecisionRun.Sending) {
                runs
            } else {
                isStarted = true
                (runs + (id to DecisionRun.Sending(decision))).toImmutableMap()
            }
        }
        if (!isStarted) return false
        sessionCoroutineScope.launch {
            // A tap on the card's notification still waiting for its run sends nothing now: this decision is the person's latest (W5 § 11.2)
            runCatchingExceptions { actionQueue.dropWaiting(matrixClient.sessionId, id.value) }
                .onFailure { Timber.w("Couldn't drop a notification's tap of approval %s: %s", id.value, it.javaClass.simpleName) }
            val outcome = decisions.decide(id, decision)
            Timber.i("Approval %s of agent %s: %s", id.value, agentId.value, outcome::class.simpleName)
            if (outcome.mayHaveChangedTheCard()) rereadAfterDecision(agentId)
            // One step with [watch]'s end: an answer is either given to an open card or said here, never left over for a later one
            val unseen = synchronized(lock) {
                val answer = DecisionRun.Answered(decision, outcome, wasUnclear = id in unclear)
                if (outcome is DecideOutcome.Unclear) unclear += id
                if (id in watchers) {
                    runsState.update { (it + (id to answer)).toImmutableMap() }
                    null
                } else {
                    runsState.update { (it - id).toImmutableMap() }
                    answer
                }
            }
            unseen?.let { sayUnseen(it, id) }
        }
        return true
    }

    /** What waits and the activity may have changed: read again now, as iOS waits for the stream to say so. */
    private fun rereadAfterDecision(agentId: AgentId) {
        val resources = buildList {
            add(AgentsResource.NeedsAction)
            add(AgentsResource.HubActivity)
            ActivityFilter.entries.forEach { add(AgentsResource.Activity(agentId, it)) }
        }.filter { it == AgentsResource.NeedsAction || store.read(it).value !is AgentsRead.Loading }
        resources.forEach { sessionCoroutineScope.launch { store.reread(it) } }
    }

    /** Only what the person must know and can't learn from the card list: a recorded decision whose message wasn't delivered. */
    private fun sayUnseen(answer: DecisionRun.Answered, id: ApprovalId) {
        if ((answer.outcome as? DecideOutcome.Recorded)?.delivery == Delivery.SendFailed) {
            undeliveredState.update { (it + id).toImmutableSet() }
        }
    }
}

/** Nothing was sent or decided for these. */
private fun DecideOutcome.mayHaveChangedTheCard(): Boolean = when (this) {
    is DecideOutcome.NotActed,
    DecideOutcome.AgentPaused,
    DecideOutcome.InFlight -> false
    else -> true
}
