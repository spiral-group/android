/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndTry
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsClock
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStore
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralOwedEnds
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The removals of my own assistants for one signed-in account, for as long as it is open: one the server never answered is sent again until
 * it does, whatever became of its call. The person isn't told of it (operator, 2026-12-22, «Нічого не показувати»).
 */
interface OwedEnds {
    /** Removes the assistant of [sessionId] for a tap on Remove; the answer to this one sending. */
    suspend fun end(sessionId: String): AgentCenterAnswer.Http

    /** The person uses [sessionId] again: a removal still owed for it is forgotten. Heard before anything asked afterwards. */
    fun usedAgain(sessionId: String)

    /**
     * Sends an add with [send], and answers what it did. What is owed goes first, and the add waits until none of it is on its way: a removal
     * the server takes then ends the old session, and the add makes a new one. Else the add takes the old one up; so while it is out no
     * removal goes again, and the one owed for the session it was answered with is forgotten.
     */
    suspend fun add(send: suspend () -> AgentCenterAnswer.Http): AgentCenterAnswer.Http

    /** Rust looks at what is owed, and what it sends is waited for: the work of a job, which mustn't end before it. */
    suspend fun look()

    /** The server answered a removal that was sent again. */
    val answers: SharedFlow<Unit>
}

/** A removal's answer: [status] 0 when none came. */
data class EndAnswer(val status: Int, val body: String = "", val retryAfter: String? = null)

/**
 * Drives Rust's [SpiralOwedEnds]: does what each step says and tells it what happened. Every decision is Rust's.
 *
 * What is asked runs one after another, its text stored and its job set before anything is sent: so no removal is on its way unremembered,
 * and an older text is never written over a newer one.
 */
internal class DefaultOwedEnds(
    /** Rust's, from the stored text; closed here, with [scope]. */
    private val createCore: (stored: String?, clock: OwedEndsClock) -> SpiralOwedEnds,
    private val text: OwedEndsText,
    private val send: suspend (sessionId: String) -> EndAnswer,
    /** When Rust looks next, null when nothing is owed: for a process that is gone by then ([OwedEndsWork]). */
    private val setWork: suspend (atMs: Long?) -> Unit,
    /** The account's: a sign-out ends all of this. */
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val clock: CallClock,
    private val wallClock: SystemClock,
    /** Whether there is a network, and whether the app is in front. */
    isOnline: Flow<Boolean>,
    isInForeground: Flow<Boolean>,
) : OwedEnds {
    private val asked = Channel<suspend (SpiralOwedEnds) -> Unit>(Channel.UNLIMITED)
    private val out = MutableStateFlow(0)
    private val answered = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val answers: SharedFlow<Unit> = answered.asSharedFlow()

    /** What Rust last said to store that isn't on the disk yet. */
    private var toStore: OwedEndsStore? = null
    private var timer: Job? = null

    init {
        scope.launch(dispatcher) {
            createCore(text.read(), now()).use { core ->
                take(core.look(now()))
                asked.consumeEach { it(core) }
            }
        }
        // A start on a network, or in front, was looked at already
        scope.launch { isOnline.drop(1).filter { it }.collect { ask { core -> take(core.wake(now())) } } }
        scope.launch { isInForeground.drop(1).filter { it }.collect { ask { core -> take(core.look(now())) } } }
    }

    override suspend fun end(sessionId: String): AgentCenterAnswer.Http {
        val sending = CompletableDeferred<OwedEndTry>()
        ask { core ->
            val said = core.sending(sessionId, now())
            // On its way from here on, so that an add asked for next waits for it
            out.update { it + 1 }
            take(said.step)
            sending.complete(said.ownTry)
        }
        val answer = send(sending.await(), isAgain = false)
        return AgentCenterAnswer.Http(answer.status, answer.body)
    }

    override fun usedAgain(sessionId: String) = ask { core -> take(core.usedAgain(sessionId, now())) }

    override suspend fun add(send: suspend () -> AgentCenterAnswer.Http): AgentCenterAnswer.Http {
        settle { it.wake(now()) }
        var answer = AgentCenterAnswer.Http(status = 0, body = "")
        try {
            // From here on none goes again; one that went between the two is waited for
            settle { it.adding(now()) }
            return send().also { answer = it }
        } finally {
            // Whatever came of it, a cancelled one too: Rust counts them, and holds the rest until then
            ask { core -> take(core.added(answer.status, answer.body, now())) }
        }
    }

    override suspend fun look() = settle { it.look(now()) }

    /** Returns once no removal is on its way. */
    private suspend fun settle(step: (SpiralOwedEnds) -> OwedEndsStep) {
        val taken = CompletableDeferred<Unit>()
        ask { core ->
            take(step(core))
            taken.complete(Unit)
        }
        taken.await()
        out.first { it == 0 }
    }

    private fun ask(block: suspend (SpiralOwedEnds) -> Unit) {
        // Refused by nobody: once the account is gone, nobody reads it
        asked.trySend(block)
    }

    /** In this order: what is to be stored, then what is to be sent. */
    private suspend fun take(step: OwedEndsStep) {
        step.store?.let { toStore = it }
        lookAt(step.nextLookAtMs)
        store()
        setWork(step.nextLookAtMs)
        for (again in step.sends) {
            out.update { it + 1 }
            scope.launch(dispatcher) { send(again, isAgain = true) }
        }
    }

    /** A text that couldn't be stored holds nothing back, and is tried again with the next step. */
    private suspend fun store() {
        val isStored = when (val store = toStore) {
            is OwedEndsStore.Write -> text.write(store.data)
            OwedEndsStore.Remove -> text.write(null)
            null -> return
        }
        if (isStored) toStore = null
    }

    /** One sending, counted as [out] already, until Rust has heard what came of it. */
    private suspend fun send(endTry: OwedEndTry, isAgain: Boolean): EndAnswer {
        // One that broke is one without an answer: Rust must hear of it, and an add mustn't wait for it for ever
        val answer = runCatchingExceptions { send(endTry.sessionId) }.getOrElse {
            Timber.w("A removal broke: %s", it.javaClass.simpleName)
            EndAnswer(status = 0)
        }
        ask { core ->
            // One that goes again at once is out before this one is not
            take(core.answered(endTry, answer.status, answer.retryAfter, now()))
            out.update { it - 1 }
            if (isAgain && answer.status != 0) answered.tryEmit(Unit)
        }
        return answer
    }

    /** The one timer, in place of the last step's. */
    private fun lookAt(atMs: Long?) {
        timer?.cancel()
        timer = atMs?.let {
            scope.launch(dispatcher) {
                delay(it - clock.now())
                ask { core -> take(core.look(now())) }
            }
        }
    }

    private fun now() = OwedEndsClock(nowMs = clock.now(), epochMs = wallClock.epochMillis())
}
