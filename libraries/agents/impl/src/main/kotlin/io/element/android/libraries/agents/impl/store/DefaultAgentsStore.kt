/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.store

import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.core.AgentsCoreFactory
import io.element.android.libraries.agents.api.core.AgentsCoreRead
import io.element.android.libraries.agents.api.core.AgentsCoreView
import io.element.android.libraries.agents.api.core.AgentsEffect
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.core.AgentsRetryTicket
import io.element.android.libraries.agents.api.core.FailureCode
import io.element.android.libraries.agents.api.core.ReadOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.coroutine.childScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.platformsync.api.SessionStartHook
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration

/**
 * The values of the session's Agents tab and the reads behind them; [AgentsCoreFactory]'s core says what is read and what is written.
 *
 * The values and the core change together under [lock], and what the core asks for is performed after it. All of it belongs to one
 * [Life], which ends with the session's screens: what its requests answer afterwards finds another one, or none.
 *
 * One per Matrix client ([AgentsStores]): a session graph made anew with a recreated activity shows what is held, and the stream goes on
 * keeping it, instead of reading it all again.
 */
class DefaultAgentsStore(
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val reader: AgentsReader,
    private val coreFactory: AgentsCoreFactory,
) : AgentsStore, SessionStartHook {
    private val lock = Any()
    private var life: Life? = null

    /** The session's screens are gone: nothing is read or held until they are there again. */
    private var isEnded = false
    private var lastOwner = 0L

    private val flows = HashMap<AgentsResourceKey, MutableStateFlow<AgentsRead<Any>>>()
    private val waitingFlows = HashMap<AgentsResourceKey, MutableStateFlow<Boolean>>()

    /** The agents joined to each room as the room last said, by Matrix id; a room is here once the room has said. */
    private val joinedAgentsByRoom = HashMap<String, Set<String>>()
    private val spaces = MutableStateFlow(SpacesRead(spaces = null, isReading = false, hasFailed = false))

    /** Moves with every step. */
    private val steps = MutableStateFlow(0L)

    private val _syncLine = MutableStateFlow<SyncLine?>(null)
    override val syncLine: StateFlow<SyncLine?> = _syncLine

    private val _needsActionCount = MutableStateFlow<Int?>(null)
    override val needsActionCount: StateFlow<Int?> = _needsActionCount

    init {
        sessionCoroutineScope.coroutineContext.job.invokeOnCompletion { onSessionEnded() }
    }

    override fun onSessionStarted() = synchronized(lock) { isEnded = false }

    override fun onSessionEnded() {
        val ended = synchronized(lock) {
            isEnded = true
            val current = life
            life = null
            publish()
            current
        }
        ended?.end()
    }

    override fun <T : Any> read(resource: AgentsResource<T>): StateFlow<AgentsRead<T>> = synchronized(lock) {
        // A resource names the type of its value.
        @Suppress("UNCHECKED_CAST")
        flows.getOrPut(resource.key) { followedWhileCollected(current(resource.key)) } as StateFlow<AgentsRead<T>>
    }

    override fun show(resource: AgentsResource<*>): AutoCloseable {
        val owner = synchronized(lock) { ++lastOwner }
        step { it.core.show(resource.key, owner) }
        val isClosed = AtomicBoolean()
        return AutoCloseable {
            if (!isClosed.getAndSet(true)) step { it.core.stopShowing(resource.key, owner) }
        }
    }

    override fun refresh(resource: AgentsResource<*>) = step { it.core.refresh(resource.key) }

    override suspend fun reread(resource: AgentsResource<*>) {
        step { it.core.reread(resource.key) }
        steps.first { synchronized(lock) { life?.core?.isReading(resource.key) != true } }
    }

    override suspend fun loadMore(resource: AgentsResource<*>): AgentsResult<Unit> {
        val page = synchronized(lock) {
            val life = life ?: return AgentsResult.Success(Unit)
            val key = resource.key
            // Two screens, or two frames, that ask for a page ask for one.
            life.pages[key]?.takeIf { it.isActive } ?: life.scope.async { readMore(life, key) }.also { life.pages[key] = it }
        }
        return try {
            page.await()
        } catch (e: CancellationException) {
            // The session's screens went; or the caller did.
            if (!currentCoroutineContext().isActive) throw e
            AgentsResult.Success(Unit)
        }
    }

    override fun isWaitingForTheAgent(resource: AgentsResource.ToolsCatalog): StateFlow<Boolean> = synchronized(lock) {
        waitingFlows.getOrPut(resource.key) { MutableStateFlow(isWaiting(resource.key)) }
    }

    override fun roomAgentsChanged(roomId: RoomId, joined: Set<UserId>) {
        val woken = synchronized(lock) {
            val now = joined.mapTo(HashSet()) { it.value }
            val before = joinedAgentsByRoom.put(roomId.value, now)
            val newcomers = before?.let { now - it }.orEmpty()
            val life = life ?: return
            life.joinWaits.filterKeys { it.roomId == roomId.value }.flatMap { (resource, waits) ->
                val wakes = when (val matrixUserId = life.matrixUserId(resource)) {
                    // An agent whose Matrix id isn't known here is woken by any agent's join, rather than not at all
                    null -> newcomers.isNotEmpty()
                    else -> matrixUserId in newcomers || before == null && matrixUserId in now
                }
                if (wakes) waits.toList() else emptyList()
            }
        }
        woken.forEach { it.agentJoined() }
    }

    override fun roomAgentsUnwatched(roomId: RoomId) {
        synchronized(lock) { joinedAgentsByRoom -= roomId.value }
    }

    override suspend fun <T> withAgentJoinWait(resource: AgentsResource.ToolsCatalog, block: suspend (wait: suspend (Duration) -> Unit) -> T): T {
        val key = resource.key
        val life = synchronized(lock) { if (isEnded) null else life ?: Life().also { life = it } } ?: return block { delay(it) }
        val wait = AgentJoinWait(isAgentJoined = { synchronized(lock) { isJoined(life, key) } }, onWaiting = {})
        synchronized(lock) { life.joinWaits.getOrPut(key) { HashSet() } += wait }
        return try {
            block { wait.wait(it) }
        } finally {
            synchronized(lock) { life.forget(key, wait) }
        }
    }

    override fun ownership(userId: UserId): Flow<AgentOwnership> = spaces
        .map { AgentOwnership.of(userId, it.spaces, it.isReading, it.hasFailed) }
        .distinctUntilChanged()

    override fun heldDetail(userId: UserId): AgentDetail? = synchronized(lock) {
        life?.values?.values?.firstNotNullOfOrNull { value -> (value as? AgentPage)?.detail?.takeIf { it.userId == userId } }
    }

    override fun agentEdited(answer: AgentDetail) = step { life ->
        val agentKey = AgentsResourceKey.Agent(answer.id.value)
        val heldSpaces = life.values[AgentsResourceKey.Spaces] as? AgentSpaces
        life.core.ownEdit(answer.id.value, hasCard = heldSpaces?.card(answer.id) != null) { verdict ->
            val heldPage = life.values[agentKey] as? AgentPage
            if (verdict.writeAgent && heldPage != null) life.values[agentKey] = heldPage.copy(detail = answer)
            if (verdict.writeCard && heldSpaces != null) life.values[AgentsResourceKey.Spaces] = heldSpaces.edited(answer)
        }
    }

    override fun ownerDmInvited(agentId: AgentId, roomId: RoomId?) = step { life ->
        val agentKey = AgentsResourceKey.Agent(agentId.value)
        // Its rooms and verifications stay as read; an agent not held gets nothing made up
        life.core.ownEdit(agentId.value, hasCard = false) { verdict ->
            val heldPage = life.values[agentKey] as? AgentPage
            if (verdict.writeAgent && heldPage != null) {
                life.values[agentKey] = heldPage.copy(detail = heldPage.detail.copy(isOwnerDmReachable = true, ownerDmRoomId = roomId))
            }
        }
    }

    override fun blockRemoved(agentId: AgentId, contactId: String) = step { life ->
        val key = AgentsResourceKey.Blocks(agentId.value)
        val held = life.values[key] as? Paged<*> ?: return@step
        val rest = held.items.filterNot { (it as BlockedContact).contactId == contactId }
        life.values[key] = Paged(rest.toImmutableList(), held.nextCursor)
        life.core.setRows(key, rest.size)
    }

    override fun visitorMessageRemoved(id: String) = editNeedsAction { held ->
        held.copy(visitors = held.visitors.filterNot { it.id == id }.toImmutableList())
    }

    override fun visitorMessageRestored(message: VisitorMessage) = editNeedsAction { held ->
        when {
            held.visitors.any { it.id == message.id } -> held
            else -> held.copy(visitors = (held.visitors + message).sortedByDescending { it.createdAt }.toImmutableList())
        }
    }

    private fun editNeedsAction(edit: (NeedsAction) -> NeedsAction) = step { life ->
        val held = life.values[AgentsResourceKey.NeedsAction] as? NeedsAction ?: return@step
        life.values[AgentsResourceKey.NeedsAction] = edit(held)
    }

    /** Runs [block] as one step of the core and the values; what it asks for is performed after it. Nothing while the session is ended. */
    private inline fun step(block: (Life) -> Unit) {
        val life = synchronized(lock) {
            if (isEnded) return
            val life = life ?: Life().also { life = it }
            block(life)
            publish()
            life
        }
        life.asked.trySend(Unit)
    }

    private fun publish() {
        flows.forEach { (key, flow) -> flow.value = current(key) }
        waitingFlows.forEach { (key, flow) -> flow.value = isWaiting(key) }
        val core = life?.core
        spaces.value = SpacesRead(
            spaces = life?.values?.get(AgentsResourceKey.Spaces) as? AgentSpaces,
            isReading = core?.isReading(AgentsResourceKey.Spaces) == true,
            hasFailed = core?.failure(AgentsResourceKey.Spaces) != null,
        )
        _needsActionCount.value = (life?.values?.get(AgentsResourceKey.NeedsAction) as? NeedsAction)?.items?.size
        _syncLine.value = core?.status()
        steps.update { it + 1 }
        life?.follow(followed())
    }

    /**
     * What the stream can change of what is on screen: where each resource collected stands, the spaces (whose an agent is) and the line.
     * A flow nobody collects is followed no more; its value is published anew when it is collected again.
     */
    private fun followed(): Set<AgentsCoreView> = buildSet {
        add(AgentsCoreView.Status)
        add(AgentsCoreView.Resource(AgentsResourceKey.Spaces))
        flows.filterValues { it.subscriptionCount.value > 0 }.keys.forEach { add(AgentsCoreView.Resource(it)) }
    }

    /** A flow of the store's, which the core is followed for while it is collected: its first collector and its last publish anew. */
    private fun <T> followedWhileCollected(initial: T) = MutableStateFlow(initial).also { flow ->
        sessionCoroutineScope.launch(dispatchers.io) {
            flow.subscriptionCount.map { it > 0 }.distinctUntilChanged().collect { synchronized(lock) { publish() } }
        }
    }

    private fun current(key: AgentsResourceKey): AgentsRead<Any> {
        val life = life ?: return AgentsRead.Loading
        return when (life.core.read(key)) {
            AgentsCoreRead.Loading -> AgentsRead.Loading
            AgentsCoreRead.Loaded -> life.values[key]?.let { AgentsRead.Loaded(it, isStale = life.core.isStale(key)) } ?: AgentsRead.Loading
            AgentsCoreRead.Failed -> AgentsRead.Failed(life.errors[key] ?: AgentsError.Transport)
        }
    }

    private fun isWaiting(key: AgentsResourceKey): Boolean = life?.waitingForTheAgent?.get(key)?.isNotEmpty() == true

    private fun perform(life: Life, effect: AgentsEffect) {
        when (effect) {
            is AgentsEffect.Read -> life.scope.launch {
                val joinWait = joinWait(life, effect.resource)
                answer(life, effect, readNow { reader.read(effect.resource, effect.limit, joinWait) }, joinWait)
            }
            is AgentsEffect.Retry -> life.retries[effect.ticket] = life.scope.launch {
                delay(effect.after)
                life.retries.remove(effect.ticket)
                stepOf(life) { life.core.retryDue(effect.ticket) }
            }
            is AgentsEffect.CancelRetry -> life.retries.remove(effect.ticket)?.cancel()
        }
    }

    /** Whatever happens, the ticket is answered: what it reads isn't read again before. */
    private suspend fun readNow(read: suspend () -> AgentsAnswer): AgentsAnswer = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The class only: a message can quote what was read.
        Timber.tag("Agents").e("A read broke: ${e.javaClass.simpleName}")
        AgentsAnswer.Failed(AgentsError.Transport)
    }

    /**
     * A tools catalog is read with an [AgentJoinWait] around it (iOS `fetchWaitingForTheAgent`), so its 503 waits for the agent's join and says
     * so; the room's word on its agents ([roomAgentsChanged]) wakes it.
     */
    private fun joinWait(life: Life, resource: AgentsResourceKey): AgentJoinWait? {
        if (resource !is AgentsResourceKey.ToolsCatalog) return null
        lateinit var wait: AgentJoinWait
        wait = AgentJoinWait(
            isAgentJoined = { synchronized(lock) { isJoined(life, resource) } },
            onWaiting = { stepOf(life) { life.waitingForTheAgent.getOrPut(resource) { HashSet() } += wait } },
        )
        synchronized(lock) { life.joinWaits.getOrPut(resource) { HashSet() } += wait }
        return wait
    }

    private fun isJoined(life: Life, resource: AgentsResourceKey.ToolsCatalog): Boolean {
        val joined = joinedAgentsByRoom[resource.roomId] ?: return false
        return life.matrixUserId(resource)?.let { it in joined } == true
    }

    private fun answer(life: Life, read: AgentsEffect.Read, answer: AgentsAnswer, joinWait: AgentJoinWait?) = stepOf(life) {
        // The answer, a value or a failure, ends this read's joining state together with the core's own change; another read that still waits
        // keeps it
        val catalog = read.resource as? AgentsResourceKey.ToolsCatalog
        if (joinWait != null && catalog != null) life.forget(catalog, joinWait)
        val value = (answer as? AgentsAnswer.Read)?.value?.invoke(life.values[read.resource])
        val outcome = when (answer) {
            is AgentsAnswer.Read -> if (answer.isPartial) ReadOutcome.PartlyRead else ReadOutcome.Read((value as? Paged<*>)?.items?.size ?: 0)
            is AgentsAnswer.Failed -> when {
                answer.error == AgentsError.NotFound -> ReadOutcome.NotFound
                // One retry layer: the app waited out the platform's 503 already
                answer.isAfterRetries -> ReadOutcome.FailedAfterRetries(FailureCode(answer.error.code))
                else -> ReadOutcome.Failed(FailureCode(answer.error.code))
            }
        }
        val needsAction = (answer as? AgentsAnswer.Read)?.needsAction
        if (answer is AgentsAnswer.Failed) {
            life.errors[read.resource] = answer.error
            Timber.tag("Agents").w("Could not read ${read.resource.kindName}: ${answer.error.code}")
            Timber.tag("Agents").d("Could not read ${read.resource}")
        }
        life.core.finish(read.ticket, outcome, hasNeedsAction = needsAction != null) { verdict ->
            if (verdict.write && value != null) life.values[read.resource] = value
            if (verdict.writeNeedsAction && needsAction != null) life.values[AgentsResourceKey.NeedsAction] = needsAction
            if (verdict.isGone) life.values -= read.resource
        }
    }

    /** [step], if [expected] still is the session's. */
    private inline fun stepOf(expected: Life, block: () -> Unit) {
        synchronized(lock) {
            if (life !== expected) return
            block()
            publish()
        }
        expected.asked.trySend(Unit)
    }

    /** A page after what is held; after it again when the list was read anew meanwhile, or rows between the two would be missing. */
    private suspend fun readMore(life: Life, key: AgentsResourceKey): AgentsResult<Unit> {
        repeat(MAX_PAGE_ATTEMPTS) {
            val cursor = synchronized(lock) { (life.values[key] as? Paged<*>)?.nextCursor } ?: return AgentsResult.Success(Unit)
            val answer = readNow { reader.readPage(key, cursor, key.pageSize) }
            val next = when (answer) {
                is AgentsAnswer.Failed -> return AgentsResult.Failure(answer.error)
                is AgentsAnswer.Read -> answer.value(null) as Paged<*>
            }
            var isAppended = false
            stepOf(life) {
                val held = life.values[key] as? Paged<*> ?: return AgentsResult.Success(Unit)
                if (held.nextCursor == cursor) {
                    isAppended = true
                    val all = held + next
                    life.values[key] = all
                    life.core.setRows(key, all.items.size)
                }
            }
            if (isAppended) return AgentsResult.Success(Unit)
        }
        return AgentsResult.Failure(AgentsError.Transport)
    }

    /** A row already held is never held twice. */
    private operator fun Paged<*>.plus(next: Paged<*>): Paged<Any?> {
        val held = items.mapTo(HashSet()) { it.rowId }
        return Paged((items + next.items.filterNot { it.rowId in held }).toImmutableList(), next.nextCursor)
    }

    private val Any?.rowId: Any?
        get() = when (this) {
            is ActivityRow -> id
            is BlockedContact -> contactId
            else -> this
        }

    private fun AgentSpaces.edited(answer: AgentDetail) = copy(
        spaces = spaces.map { space ->
            space.copy(agents = space.agents?.map { if (it.id == answer.id) it.edited(answer) else it }?.toImmutableList())
        }.toImmutableList()
    )

    private data class SpacesRead(val spaces: AgentSpaces?, val isReading: Boolean, val hasFailed: Boolean)

    /** What the store holds from the first thing asked of it to the end of the session's screens. */
    private inner class Life {
        val scope = sessionCoroutineScope.childScope(dispatchers.io, "AgentsStore")
        val values = HashMap<AgentsResourceKey, Any>()
        val errors = HashMap<AgentsResourceKey, AgentsError>()
        val pages = HashMap<AgentsResourceKey, Deferred<AgentsResult<Unit>>>()
        val retries = ConcurrentHashMap<AgentsRetryTicket, Job>()

        /** The tools catalog reads running now, every one of them, which the agent's join in their room may wake. */
        val joinWaits = HashMap<AgentsResourceKey.ToolsCatalog, MutableSet<AgentJoinWait>>()

        /** Of those reads, the ones the platform said wait for the agent to join the room. */
        val waitingForTheAgent = HashMap<AgentsResourceKey, MutableSet<AgentJoinWait>>()

        private val effects = ArrayDeque<AgentsEffect>()

        /** Wakes the coroutine that performs the effects. */
        val asked = Channel<Unit>(Channel.CONFLATED)

        /** The core changed by itself: what is shown is published again. */
        private val changed = Channel<Unit>(Channel.CONFLATED)
        private val watches = HashMap<AgentsCoreView, AutoCloseable>()

        val core = coreFactory.create { taken ->
            synchronized(lock) { effects += taken }
            // A step of the store's wakes it when the step is over.
            if (!Thread.holdsLock(lock)) asked.trySend(Unit)
        }

        init {
            scope.launch {
                asked.consumeEach {
                    val taken = synchronized(lock) { effects.toList().also { effects.clear() } }
                    taken.forEach { perform(this@Life, it) }
                }
            }
            scope.launch {
                changed.consumeEach { synchronized(lock) { if (life === this@Life) publish() } }
            }
        }

        /** Under [lock]: follows [views], and only them. */
        fun follow(views: Set<AgentsCoreView>) {
            (watches.keys - views).forEach { watches.remove(it)?.close() }
            (views - watches.keys).forEach { view -> watches[view] = core.watch(view) { changed.trySend(Unit) } }
        }

        /** Under [lock]: the read is answered. */
        fun forget(resource: AgentsResourceKey.ToolsCatalog, wait: AgentJoinWait) {
            joinWaits[resource]?.let { waits -> if (waits.remove(wait) && waits.isEmpty()) joinWaits.remove(resource) }
            waitingForTheAgent[resource]?.let { waits -> if (waits.remove(wait) && waits.isEmpty()) waitingForTheAgent.remove(resource) }
        }

        /** Under [lock]: the agent's Matrix id, from its card or the room's tools read. */
        fun matrixUserId(resource: AgentsResourceKey.ToolsCatalog): String? {
            val agentId = AgentId.of(resource.agentId)
            (values[AgentsResourceKey.Spaces] as? AgentSpaces)?.card(agentId)?.let { return it.userId.value }
            return (values[AgentsResourceKey.RoomTools(resource.roomId)] as? RoomToolsRead)?.agents?.firstOrNull { it.agentId == agentId }?.matrixUserId
        }

        fun end() {
            scope.cancel()
            synchronized(lock) { watches.values.toList().also { watches.clear() } }.forEach { it.close() }
        }
    }

    private companion object {
        const val MAX_PAGE_ATTEMPTS = 3
    }
}

/**
 * The core's name of a failure. Two names are final for it (SDK spiral.23): `not_found` and `forbidden` get no timed 2, 5 and 15 s retry;
 * a Retry or the next show reads again. An approval that is gone is a 404 like any other to the core; the card keeps its own words
 * ([AgentsError.ApprovalNotFound] stays the store's error).
 */
private val AgentsError.code: String
    get() = when (this) {
        AgentsError.AgentPaused -> "agent_paused"
        AgentsError.ApprovalNotFound -> FailureCode.NotFound.name
        AgentsError.Conflict -> "conflict"
        AgentsError.DisplayNameInvalidCharacters -> "display_name_invalid_characters"
        AgentsError.DisplayNameReserved -> "display_name_reserved"
        AgentsError.DisplayNameUnchecked -> "display_name_unchecked"
        AgentsError.Forbidden -> FailureCode.Forbidden.name
        AgentsError.HomeserverRefused -> "homeserver_refused"
        AgentsError.NotFound -> FailureCode.NotFound.name
        is AgentsError.Server -> "server_$status"
        AgentsError.TargetBlocked -> "target_blocked"
        AgentsError.Transport -> "transport"
        AgentsError.Unauthorized -> "unauthorized"
        AgentsError.Validation -> "validation"
    }

private val AgentsResourceKey.kindName: String
    get() = when (this) {
        is AgentsResourceKey.Activity -> "an activity"
        is AgentsResourceKey.Agent -> "an agent"
        AgentsResourceKey.AiConsent -> "the AI consent"
        is AgentsResourceKey.Blocks -> "blocks"
        is AgentsResourceKey.EditSchema -> "an edit schema"
        AgentsResourceKey.HubActivity -> "the hub's activity"
        AgentsResourceKey.NeedsAction -> "what waits"
        is AgentsResourceKey.RoomTools -> "a room's tools"
        AgentsResourceKey.Spaces -> "the spaces"
        is AgentsResourceKey.ToolsCatalog -> "a tools catalog"
        is AgentsResourceKey.Usage -> "a usage"
    }
