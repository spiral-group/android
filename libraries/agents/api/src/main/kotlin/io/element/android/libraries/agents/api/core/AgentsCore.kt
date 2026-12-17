/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.core

import io.element.android.libraries.platformsync.api.SyncLine
import kotlin.time.Duration

/** Names a read, so that its answer finds it. */
@JvmInline
value class AgentsTicket(val value: Long)

/** Names a wait before a retry, so that its end finds it. */
@JvmInline
value class AgentsRetryTicket(val value: Long)

/**
 * The app's own name of why a read failed. Never a message, an id or a text of a person's. [NotFound] (a 404) and [Forbidden] (a 403) are
 * final to the core: no wait of its own follows.
 */
@JvmInline
value class FailureCode(val name: String) {
    companion object {
        val NotFound = FailureCode("not_found")
        val Forbidden = FailureCode("forbidden")
    }
}

/** What the Agents tab reads. Ids of agents are lower-case. */
sealed interface AgentsResourceKey {
    /** The spaces and every space's agent cards. */
    data object Spaces : AgentsResourceKey

    /** One agent's read model, rooms and pending verifications. */
    data class Agent(val agentId: String) : AgentsResourceKey

    data class Activity(val agentId: String, val filter: String) : AgentsResourceKey

    data class Usage(val agentId: String) : AgentsResourceKey

    data class Blocks(val agentId: String) : AgentsResourceKey

    /** What waits for the owner, and the visitors' entries. */
    data object NeedsAction : AgentsResourceKey

    /** Every agent's activity. */
    data object HubActivity : AgentsResourceKey

    data class RoomTools(val roomId: String) : AgentsResourceKey

    data class ToolsCatalog(val agentId: String, val roomId: String) : AgentsResourceKey

    data object AiConsent : AgentsResourceKey

    data class EditSchema(val agentId: String) : AgentsResourceKey

    /** The rows a first read asks for, where the resource is a page that grows. */
    val pageSize: Int?
        get() = when (this) {
            is Activity, HubActivity -> 25
            is Blocks -> 50
            else -> null
        }
}

enum class AgentsCoreRead {
    /** Nothing to show yet: a read is on its way or about to start. */
    Loading,

    /** There is a value, also after a later failure. */
    Loaded,

    /** Nothing to show: the last read failed. */
    Failed,
}

sealed interface ReadOutcome {
    /** [rows] of a page that grows; 0 for anything else. */
    data class Read(val rows: Int) : ReadOutcome

    /** Part of it was read, and the last of the rest was kept: shown and read again. */
    data object PartlyRead : ReadOutcome

    data object NotFound : ReadOutcome

    data class Failed(val code: FailureCode) : ReadOutcome

    /**
     * It failed after the app's own retries (a tools catalog's 503 the service waited out): the core shows the failure and its Retry, and
     * schedules no retry of its own on top (one retry layer, Rust `Outcome::FailedAfterRetries`).
     */
    data class FailedAfterRetries(val code: FailureCode) : ReadOutcome
}

/** What the store does with an answer. */
data class ReadVerdict(
    /** Write what was read. Otherwise something newer is held. */
    val write: Boolean,
    /** Write the answer's part into [AgentsResourceKey.NeedsAction]. */
    val writeNeedsAction: Boolean,
    /** Drop what is held: the agent is gone. */
    val isGone: Boolean,
)

/** Which of the values an own edit is written into at once. */
data class OwnEditVerdict(val writeAgent: Boolean, val writeCard: Boolean)

sealed interface AgentsEffect {
    /** Read it, then [AgentsCore.finish], once, whatever came of it. */
    data class Read(val resource: AgentsResourceKey, val ticket: AgentsTicket, val limit: Int?) : AgentsEffect

    /** Wait, then [AgentsCore.retryDue]. */
    data class Retry(val resource: AgentsResourceKey, val ticket: AgentsRetryTicket, val after: Duration) : AgentsEffect

    /** The wait is over before its time. */
    data class CancelRetry(val resource: AgentsResourceKey, val ticket: AgentsRetryTicket) : AgentsEffect
}

/** What a store follows of the core, to learn of a change that no call of its own made (the stream's). */
sealed interface AgentsCoreView {
    /** Where a resource stands: loading, loaded or failed, read or not, stale or not. */
    data class Resource(val resource: AgentsResourceKey) : AgentsCoreView

    /** The line at the top. */
    data object Status : AgentsCoreView
}

/**
 * The Agents tab's merge rules (W4 § 6), the SDK's platform sync's (R1): which resource is read again and when, and whether an answer may
 * be written. It never sees a value.
 *
 * Every call is one quick step; what it asks for goes to the sink of [AgentsCoreFactory.create], in the order of the steps. No call may
 * come from inside another's writer. One is for one session: never use it, or a ticket of it, for another.
 */
interface AgentsCore {
    /** The line at the top of the Agents tab's screens. */
    fun status(): SyncLine?

    /**
     * [onChange] runs once at once and after each change of [view], off the core's steps, until the handle is closed. It must be quick and
     * must not call the core.
     */
    fun watch(view: AgentsCoreView, onChange: () -> Unit): AutoCloseable

    fun read(resource: AgentsResourceKey): AgentsCoreRead

    /** Why its last read failed, also beside a value. */
    fun failure(resource: AgentsResourceKey): FailureCode?

    fun isReading(resource: AgentsResourceKey): Boolean

    /** It is read again when it shows. */
    fun isStale(resource: AgentsResourceKey): Boolean

    /** A screen shows it: read now if it never was, or went stale. [owner] is a number the store counts up. */
    fun show(resource: AgentsResourceKey, owner: Long)

    fun stopShowing(resource: AgentsResourceKey, owner: Long)

    /** A screen came into view, or the person tapped Retry: it is read, or the read on its way answers for it. */
    fun refresh(resource: AgentsResourceKey)

    /** Read by a request that leaves after this call; answered when [isReading] ends. */
    fun reread(resource: AgentsResourceKey)

    /** The store appended a page to what it holds, or took a row out of it. */
    fun setRows(resource: AgentsResourceKey, rows: Int)

    /** The person edited an agent, and the server answered with it. [hasCard]: a card that is held is its. [write] runs inside the step. */
    fun ownEdit(agentId: String, hasCard: Boolean, write: (OwnEditVerdict) -> Unit)

    /** The server took the person's consent or refusal. [write] runs inside the step. */
    fun consentWritten(write: () -> Unit)

    /** The write of the consent failed, and may have landed. */
    fun consentWriteFailed()

    /**
     * A read ended. A ticket that was answered already does nothing. [hasNeedsAction]: the answer to a read of
     * [AgentsResourceKey.HubActivity] holds what waits too. [write] runs inside the step, so nothing comes between the verdict and
     * what is written for it.
     */
    fun finish(ticket: AgentsTicket, outcome: ReadOutcome, hasNeedsAction: Boolean, write: (ReadVerdict) -> Unit)

    /** The wait of an [AgentsEffect.Retry] is over. */
    fun retryDue(ticket: AgentsRetryTicket)
}

/**
 * A core of nothing read and nothing shown. The store asks for one each time the session's screens start, so also twice in one
 * session of the Matrix client (an activity made anew), and never goes back to the one before. The SDK's core lives as long as the client,
 * so the factory makes it forget everything first; its tickets and effects of before don't come out of the new one.
 */
fun interface AgentsCoreFactory {
    /** [effects] takes what the core asks for, on any thread, during a step or after it. */
    fun create(effects: (List<AgentsEffect>) -> Unit): AgentsCore
}
