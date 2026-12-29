/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.agentcenter

/**
 * The removals of my own assistants that the server never answered, for one signed-in account (Rust's `call::owed_end`): each is sent again
 * until the server says something, for 24 hours, 48 where none answers, across the end of its call and a restart. Which and when is Rust's.
 *
 * Each call returns an [OwedEndsStep], done in its order: what to store, then what to send. Calls come one after another, from one place.
 * One object per account, in one process: a second would store over the first. After [close] nothing may be called.
 */
interface SpiralOwedEnds : AutoCloseable {
    /** The app is about to send the removal of [sessionId] itself: its step is done before that, and its answer handed to [answered]. */
    fun sending(sessionId: String, clock: OwedEndsClock): OwedEndsSending

    /** What came of [endTry]: [status] 0 when no answer did, [retryAfter] the header as it stands. */
    fun answered(endTry: OwedEndTry, status: Int, retryAfter: String?, clock: OwedEndsClock): OwedEndsStep

    /** The person uses [sessionId] again ([AgentCenterStep.usedSessions]): its removal is owed no more. */
    fun usedAgain(sessionId: String, clock: OwedEndsClock): OwedEndsStep

    /** A network came back, or an add is about to go, which then waits until no removal is out: [adding] doesn't call one back. */
    fun wake(clock: OwedEndsClock): OwedEndsStep

    /** An add is sent now, of whichever assistant: until its [added] no removal goes again, for two minutes at most. */
    fun adding(clock: OwedEndsClock): OwedEndsStep

    /**
     * That add is over: once for each [adding], also after its call, with the answer as it came, [status] 0 and an empty [body] where none did,
     * as when it broke or was cancelled. The removal owed for the session it names is forgotten; what else is due goes now.
     */
    fun added(status: Int, body: String, clock: OwedEndsClock): OwedEndsStep

    /** At the account's start, at [OwedEndsStep.nextLookAtMs], and on coming back to the foreground. */
    fun look(clock: OwedEndsClock): OwedEndsStep
}

/** One moment on both clocks: [nowMs] monotonic and counting while the phone sleeps, [epochMs] the wall clock. */
data class OwedEndsClock(val nowMs: Long, val epochMs: Long)

/** One sending of the removal of [sessionId]; the ID isn't for the log. */
data class OwedEndTry(val sessionId: String, val tryId: Long) {
    override fun toString(): String = "OwedEndTry($tryId)"
}

/** [ownTry]: the app's own sending. [step]: done before it. */
data class OwedEndsSending(val ownTry: OwedEndTry, val step: OwedEndsStep)

/**
 * @property store what to do with the account's text; null leaves it.
 * @property sends the removals to send now, after that.
 * @property nextLookAtMs when to look, on the monotonic clock, in place of the last step's; null when nothing is owed.
 */
data class OwedEndsStep(
    val store: OwedEndsStore?,
    val sends: List<OwedEndTry>,
    val nextLookAtMs: Long?,
)

sealed interface OwedEndsStore {
    /** Writes [data], opaque, in place of what is there. */
    data class Write(val data: String) : OwedEndsStore {
        override fun toString(): String = "Write"
    }

    data object Remove : OwedEndsStore
}
