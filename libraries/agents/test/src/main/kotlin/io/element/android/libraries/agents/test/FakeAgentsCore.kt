/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.core.AgentsCore
import io.element.android.libraries.agents.api.core.AgentsCoreFactory
import io.element.android.libraries.agents.api.core.AgentsCoreRead
import io.element.android.libraries.agents.api.core.AgentsCoreView
import io.element.android.libraries.agents.api.core.AgentsEffect
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.core.AgentsRetryTicket
import io.element.android.libraries.agents.api.core.AgentsTicket
import io.element.android.libraries.agents.api.core.FailureCode
import io.element.android.libraries.agents.api.core.OwnEditVerdict
import io.element.android.libraries.agents.api.core.ReadOutcome
import io.element.android.libraries.agents.api.core.ReadVerdict
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.platformsync.test.CoreDelivery
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A stand-in for the SDK's Agents tab core (R1) in JVM tests, where its native library can't load: the stores' own tests need a core
 * that answers like one. Its default answers are the Kotlin model the app ran before R1, without the stream, and not the rules: those are
 * the SDK's and are tested there; a test that is about what the store does with an answer scripts it ([scriptedVerdict]). Like the SDK's,
 * [watch] tells only a change of its view, and what it asks for comes after the step, off the caller's stack, through [delivery].
 * [calls] is every call the store made, in order. [markEverythingStale] and [rereadStaleShown] stand for what the stream does, [status]
 * for its line.
 */
class FakeAgentsCore(
    private val effects: (List<AgentsEffect>) -> Unit,
    private val retryDelays: List<Duration> = defaultRetryDelays,
    private val delivery: CoreDelivery = CoreDelivery.onOwnThread(),
) : AgentsCore {
    /** A call of the store's: its name and the resource it named, if any. */
    data class Call(val name: String, val resource: AgentsResourceKey? = null)

    /** A read on its way, with the generations it left at. */
    private data class Read(
        val ticket: AgentsTicket,
        val isCatchUp: Boolean,
        val ownWrites: Long,
        val consentGeneration: Long,
        val needsActionGeneration: Long,
        val limit: Int?,
        /** A screen came into view, or a person asked; not a tick, a retry or a change. */
        val isAsked: Boolean,
        /** What it reads changed meanwhile: one more read after it. */
        val again: Boolean = false,
        val isAskedAgain: Boolean = false,
    )

    private val lock = Any()
    private val asked = mutableListOf<AgentsEffect>()
    private val _calls = mutableListOf<Call>()

    /** Every call of the store's, in order. */
    val calls: List<Call> get() = synchronized(lock) { _calls.toList() }

    /** When it returns a verdict, [finish] hands that one to the store instead of the model's; the model still moves as it would. */
    @Volatile var scriptedVerdict: ((resource: AgentsResourceKey, outcome: ReadOutcome) -> ReadVerdict?)? = null

    /** What has a value, with its rows. */
    private val loaded = HashMap<AgentsResourceKey, Int>()

    /** Why the last read failed; a read that succeeds ends it. */
    private val failures = HashMap<AgentsResourceKey, FailureCode>()

    /** Catch-up reads on their way. */
    private var catchUp = 0

    private val shown = LinkedHashMap<AgentsResourceKey, MutableSet<Long>>()
    private val stale = LinkedHashSet<AgentsResourceKey>()
    private val reads = HashMap<AgentsResourceKey, Read>()

    /** Failed reads in a row of what is shown. */
    private val failedReads = HashMap<AgentsResourceKey, Int>()
    private val retries = HashMap<AgentsResourceKey, AgentsRetryTicket>()

    /** Moves whenever what waits may have changed: a hub's answer to a request made before that is older and doesn't write it. */
    private var needsActionGeneration = 0L

    /** Moves with every consent written: an older read doesn't write. */
    private var consentGeneration = 0L

    /** Moves with each own edit written into a resource: an older read doesn't write. */
    private val ownWrites = HashMap<AgentsResourceKey, Long>()

    private var lastTicket = 0L

    /** The line the stream would show. */
    var status: SyncLine? = null
        set(value) {
            field = value
            changed()
        }

    private class Watcher(val view: AgentsCoreView, var last: Any?, val onChange: () -> Unit)

    private val watchers = mutableListOf<Watcher>()

    /** What is followed now. */
    val watched: List<AgentsCoreView> get() = synchronized(lock) { watchers.map { it.view } }

    override fun status(): SyncLine? = status

    override fun watch(view: AgentsCoreView, onChange: () -> Unit): AutoCloseable {
        val watcher = synchronized(lock) { Watcher(view, valueOf(view), onChange).also { watchers += it } }
        onChange()
        return AutoCloseable { synchronized(lock) { watchers -= watcher } }
    }

    /** As the SDK's view: where the resource stands, not whether it is stale. */
    private fun valueOf(view: AgentsCoreView): Any? = when (view) {
        is AgentsCoreView.Resource -> Triple(read(view.resource), isReading(view.resource), failure(view.resource))
        AgentsCoreView.Status -> status
    }

    /** Each watcher whose view changed hears of it once. */
    private fun changed() = synchronized(lock) {
        watchers.filter { watcher ->
            val value = valueOf(watcher.view)
            (value != watcher.last).also { if (it) watcher.last = value }
        }
    }.forEach { it.onChange() }

    override fun read(resource: AgentsResourceKey): AgentsCoreRead = synchronized(lock) {
        when {
            resource in loaded -> AgentsCoreRead.Loaded
            resource in failures -> AgentsCoreRead.Failed
            else -> AgentsCoreRead.Loading
        }
    }

    override fun failure(resource: AgentsResourceKey): FailureCode? = synchronized(lock) { failures[resource] }

    override fun isReading(resource: AgentsResourceKey): Boolean = synchronized(lock) { resource in reads }

    override fun isStale(resource: AgentsResourceKey): Boolean = synchronized(lock) { resource in stale }

    override fun show(resource: AgentsResourceKey, owner: Long) = step {
        _calls += Call("show", resource)
        shown.getOrPut(resource) { mutableSetOf() } += owner
        // A read on its way reads it for this screen too.
        val isMissing = resource !in loaded && resource !in reads
        if (isMissing || resource in stale) readAnew(resource)
    }

    override fun stopShowing(resource: AgentsResourceKey, owner: Long) = step {
        _calls += Call("stopShowing", resource)
        val owners = shown[resource] ?: return@step
        owners -= owner
        if (owners.isEmpty()) {
            shown -= resource
            // Read when it shows again.
            endRetries(resource)
        }
    }

    override fun refresh(resource: AgentsResourceKey) = step {
        _calls += Call("refresh", resource)
        val read = reads[resource]
        if (read == null) {
            readAnew(resource)
        } else {
            forgetFailureOfNothingShown(resource)
            // It answers for whoever asks now.
            reads[resource] = read.copy(isAsked = true)
        }
    }

    override fun reread(resource: AgentsResourceKey) = step {
        _calls += Call("reread", resource)
        readAnew(resource)
    }

    override fun setRows(resource: AgentsResourceKey, rows: Int) = step {
        _calls += Call("setRows", resource)
        if (resource in loaded) loaded[resource] = rows
    }

    override fun ownEdit(agentId: String, hasCard: Boolean, write: (OwnEditVerdict) -> Unit) = step {
        _calls += Call("ownEdit", AgentsResourceKey.Agent(agentId))
        val agent = AgentsResourceKey.Agent(agentId)
        val verdict = OwnEditVerdict(
            writeAgent = agent in loaded,
            writeCard = hasCard && AgentsResourceKey.Spaces in loaded,
        )
        if (verdict.writeAgent) failures -= agent
        if (verdict.writeCard) failures -= AgentsResourceKey.Spaces
        write(verdict)
        for (resource in listOf(agent, AgentsResourceKey.Spaces)) {
            // A read that left before the edit doesn't put the older copy back; the one after it follows what the answer doesn't carry.
            ownWrites[resource] = ownWritesOf(resource) + 1
            markStale(resource)
        }
    }

    override fun consentWritten(write: () -> Unit) = step {
        _calls += Call("consentWritten", null)
        consentGeneration += 1
        setLoaded(AgentsResourceKey.AiConsent, 0)
        stale -= AgentsResourceKey.AiConsent
        write()
    }

    override fun consentWriteFailed() = step {
        _calls += Call("consentWriteFailed")
        markStale(AgentsResourceKey.AiConsent)
    }

    /** The foreground came back: what is shown and stale is read now, whether its retries are spent or not. */
    fun rereadStaleShown() = step {
        for (resource in stale.filter { it in shown && !isCutByRead(it) }) {
            endRetries(resource)
            startRead(resource)
        }
    }

    /** The stream said changes were missed. */
    fun markEverythingStale() = step {
        stale += loaded.keys
        stale += shown.keys
        needsActionGeneration += 1
        for (resource in shown.keys) {
            if (!isCutByRead(resource)) startRead(resource, isCatchUp = true)
        }
    }

    override fun finish(ticket: AgentsTicket, outcome: ReadOutcome, hasNeedsAction: Boolean, write: (ReadVerdict) -> Unit) = step {
        val (resource, read) = reads.entries.firstOrNull { it.value.ticket == ticket } ?: return@step
        _calls += Call("finish", resource)
        reads -= resource
        if (read.isCatchUp) catchUp -= 1

        val isRead = outcome is ReadOutcome.Read
        val writeNeedsAction = resource == AgentsResourceKey.HubActivity && isRead && hasNeedsAction &&
            read.needsActionGeneration == needsActionGeneration
        if (writeNeedsAction) writeNeedsAction()

        // A consent written meanwhile is the answer, also to a read that failed.
        val isAnsweredByWrite = resource == AgentsResourceKey.AiConsent && read.consentGeneration != consentGeneration && resource in loaded
        val heldRows = loaded[resource] ?: 0
        val isCut = isRead && !read.isAsked && read.limit != null && resource.pageSize != null && heldRows > read.limit
        var writeValue = false
        var isGone = false
        when {
            isAnsweredByWrite -> {
                failures -= resource
                endRetries(resource)
            }
            isCut -> {
                // A page was appended since the read left: its answer is shorter than what the person scrolled to.
                failures -= resource
                stale += resource
                endRetries(resource)
            }
            outcome is ReadOutcome.Read -> {
                writeValue = writeRead(resource, read, outcome.rows)
                endRetries(resource)
            }
            outcome is ReadOutcome.PartlyRead -> {
                writeValue = writeRead(resource, read, rows = 0)
                // What was read shows; the rest is as after a failed read.
                stale += resource
                scheduleRetry(resource)
            }
            outcome is ReadOutcome.NotFound && resource is AgentsResourceKey.Agent -> {
                // Deleted elsewhere: an answer, not a read to try again.
                isGone = true
                endRetries(resource)
                loaded -= resource
                failures[resource] = FailureCode.NotFound
            }
            outcome is ReadOutcome.NotFound -> failed(resource, FailureCode.NotFound)
            outcome is ReadOutcome.Failed -> failed(resource, outcome.code)
            outcome is ReadOutcome.FailedAfterRetries -> {
                // What is shown stays, with no retry of the core's own: one set by an earlier failure is cancelled too (Rust, ag-29)
                endRetries(resource)
                stale += resource
                failures[resource] = outcome.code
            }
        }
        val verdict = ReadVerdict(write = writeValue, writeNeedsAction = writeNeedsAction, isGone = isGone)
        write(scriptedVerdict?.invoke(resource, outcome) ?: verdict)

        // An own edit that came while nobody showed or held the resource marked nothing: without a read after this one a screen that
        // shows it since would be left loading.
        val isDropped = isRead && !isAnsweredByWrite && !isCut && !writeValue
        val readsAgain = read.again && (read.isAskedAgain || !isCutByRead(resource))
        if (readsAgain || isDropped && resource in shown) startRead(resource, isAsked = read.isAskedAgain)
    }

    override fun retryDue(ticket: AgentsRetryTicket) = step {
        val resource = retries.entries.firstOrNull { it.value == ticket }?.key ?: return@step
        _calls += Call("retryDue", resource)
        retries -= resource
        if (resource in shown && resource in stale && !isCutByRead(resource)) startRead(resource)
    }

    /** Runs [block] as one step; what it asked for is handed over after it, in order, off the caller's stack. */
    private inline fun step(block: () -> Unit) {
        synchronized(lock) {
            block()
            left()
            val taken = asked.toList().also { asked.clear() }
            // Under the lock (it only enqueues): batches of steps on two threads are delivered in the order of the steps
            if (taken.isNotEmpty()) delivery.handOver(taken, effects)
        }
        changed()
    }

    /**
     * The end of a call that may have started reads: the requests leave now.
     *
     * What waits may have moved after the hub's read was started and before the call ended, as when a catch-up marks both, and the
     * hub's answer is no older than that.
     */
    private fun left() {
        if (asked.any { it is AgentsEffect.Read && it.resource == AgentsResourceKey.HubActivity }) {
            reads[AgentsResourceKey.HubActivity]?.let {
                reads[AgentsResourceKey.HubActivity] = it.copy(needsActionGeneration = needsActionGeneration)
            }
        }
    }

    /** Read if it is shown; what nobody read or shows is read when it shows. */
    private fun markStale(resource: AgentsResourceKey) {
        if (resource !in loaded && resource !in shown) return
        stale += resource
        if (resource == AgentsResourceKey.NeedsAction) needsActionGeneration += 1
        if (resource in shown) startRead(resource)
    }

    /**
     * A screen asks: with nothing shown it is loading again, not failed. The core's own reads leave a failure up until an answer,
     * so that a failed page doesn't flicker at each retry.
     */
    private fun readAnew(resource: AgentsResourceKey) {
        forgetFailureOfNothingShown(resource)
        startRead(resource, isAsked = true)
    }

    private fun forgetFailureOfNothingShown(resource: AgentsResourceKey) {
        if (resource !in loaded) failures -= resource
    }

    private fun startRead(resource: AgentsResourceKey, isCatchUp: Boolean = false, isAsked: Boolean = false) {
        reads[resource]?.let {
            reads[resource] = it.copy(again = true, isAskedAgain = it.isAskedAgain || isAsked)
            return
        }
        stale -= resource
        if (resource == AgentsResourceKey.NeedsAction) needsActionGeneration += 1
        if (isCatchUp) catchUp += 1
        val ticket = AgentsTicket(nextTicket())
        val limit = limit(resource)
        reads[resource] = Read(
            ticket = ticket,
            isCatchUp = isCatchUp,
            ownWrites = ownWritesOf(resource),
            consentGeneration = consentGeneration,
            needsActionGeneration = needsActionGeneration,
            limit = limit,
            isAsked = isAsked,
        )
        asked += AgentsEffect.Read(resource, ticket, limit)
    }

    /** A page read again asks for as many rows as it holds, so a list that was scrolled keeps its length. */
    private fun limit(resource: AgentsResourceKey): Int? {
        // The whole set comes with any page of the activity.
        if (resource == AgentsResourceKey.NeedsAction) return 1
        val page = resource.pageSize ?: return null
        return maxOf(page, loaded[resource] ?: 0).coerceAtMost(READ_LIMIT)
    }

    /**
     * A read asks for [READ_LIMIT] rows at most, and one nobody asked for would take the rest from under the person's finger each
     * minute. With the stream (R1) a catch-up is rare, and does. It stays stale, so it is read when it next shows or is asked for.
     */
    private fun isCutByRead(resource: AgentsResourceKey): Boolean {
        val rows = loaded[resource] ?: 0
        return rows > READ_LIMIT
    }

    private fun ownWritesOf(resource: AgentsResourceKey): Long = ownWrites[resource] ?: 0

    private fun setLoaded(resource: AgentsResourceKey, rows: Int) {
        failures -= resource
        loaded[resource] = rows
    }

    /** `false` when the person's own edit is newer than the read. */
    private fun writeRead(resource: AgentsResourceKey, read: Read, rows: Int): Boolean {
        val isNewest = ownWritesOf(resource) == read.ownWrites
        if (isNewest) setLoaded(resource, rows)
        return isNewest
    }

    /** One request serves the hub and what waits. */
    private fun writeNeedsAction() {
        val resource = AgentsResourceKey.NeedsAction
        setLoaded(resource, 0)
        if (resource !in reads) {
            stale -= resource
            endRetries(resource)
        }
    }

    /** What is shown stays. */
    private fun failed(resource: AgentsResourceKey, code: FailureCode) {
        stale += resource
        failures[resource] = code
        scheduleRetry(resource)
    }

    private fun scheduleRetry(resource: AgentsResourceKey) {
        val attempt = failedReads[resource] ?: 0
        val after = retryDelays.getOrNull(attempt) ?: return
        if (resource !in shown || resource in retries) return
        failedReads[resource] = attempt + 1
        val ticket = AgentsRetryTicket(nextTicket())
        retries[resource] = ticket
        asked += AgentsEffect.Retry(resource, ticket, after)
    }

    private fun endRetries(resource: AgentsResourceKey) {
        failedReads -= resource
        val ticket = retries.remove(resource) ?: return
        asked += AgentsEffect.CancelRetry(resource, ticket)
    }

    private fun nextTicket(): Long {
        lastTicket += 1
        return lastTicket
    }

    companion object {
        /** The most rows one read asks for. */
        private const val READ_LIMIT = 100

        /** After the last one it waits for the foreground, a catch-up or its next show. */
        val defaultRetryDelays = listOf(2.seconds, 5.seconds, 15.seconds)
    }
}

/**
 * Makes a [FakeAgentsCore] for each life of a store, and keeps them: [latest] is the one in use. Every core delivers through [delivery]:
 * a thread of its own by default, as the SDK's; a test on virtual time passes its dispatcher's.
 */
class FakeAgentsCoreFactory(
    private val retryDelays: List<Duration> = FakeAgentsCore.defaultRetryDelays,
    val delivery: CoreDelivery = CoreDelivery.onOwnThread(),
) : AgentsCoreFactory {
    val cores = mutableListOf<FakeAgentsCore>()
    val latest: FakeAgentsCore get() = cores.last()

    override fun create(effects: (List<AgentsEffect>) -> Unit): AgentsCore = FakeAgentsCore(effects, retryDelays, delivery).also { cores += it }
}
