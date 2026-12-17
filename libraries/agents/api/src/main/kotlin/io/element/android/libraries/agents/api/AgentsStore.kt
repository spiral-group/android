/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Duration

/**
 * What the Agents tab holds of the session. Nothing is kept on the device, and all of it goes with the session's screens.
 *
 * A failed read keeps what was shown. What is shown is read again when it may have changed, the rest when it shows.
 */
interface AgentsStore {
    /** The line at the top of the Agents tab's screens. */
    val syncLine: StateFlow<SyncLine?>

    /** How many cards and verifications wait; `null` before a read succeeded, which is no badge and no 0. */
    val needsActionCount: StateFlow<Int?>

    /** Reads nothing by itself: see [show]. */
    fun <T : Any> read(resource: AgentsResource<T>): StateFlow<AgentsRead<T>>

    /** A screen shows it until it closes what this returns. See [collectShown]. */
    fun show(resource: AgentsResource<*>): AutoCloseable

    /** A screen came into view, or the person tapped Retry: it is read, unless a read is on its way. */
    fun refresh(resource: AgentsResource<*>)

    /** It is read by a request that leaves after this call, as after the person's own write; returns when it was answered. */
    suspend fun reread(resource: AgentsResource<*>)

    /** The next page of a paged list, after what is held. At its end, and with nothing held, it does nothing. */
    suspend fun loadMore(resource: AgentsResource<*>): AgentsResult<Unit>

    /** Whose the agent with this Matrix id is. Reads nothing: show [AgentsResource.Spaces]. */
    fun ownership(userId: UserId): Flow<AgentOwnership>

    /**
     * The page held of the agent with this Matrix id, as its screen last read it; `null` without one. Reads nothing. Only the person's own
     * agents name an owner DM or read it unreachable, so Message trusts what it says there while whose the agent is can't be told.
     */
    fun heldDetail(userId: UserId): AgentDetail?

    /** The server's answer to the person's own edit, for every screen that holds the agent. */
    fun agentEdited(answer: AgentDetail)

    /**
     * The platform invited the person back into their DM with the agent, which makes it reachable at once on the server: every screen
     * holding the agent says so before a read does, and names [roomId], the room it answered, as the owner DM (`null` when its answer
     * named none this build can read).
     */
    fun ownerDmInvited(agentId: AgentId, roomId: RoomId?)

    /**
     * Whether a read of [resource] waits for its agent to join the room now: the platform said it hasn't yet (`/tools`' 503), and the room
     * doesn't show it joined. A screen says the agent is joining rather than loading. Reads nothing.
     */
    fun isWaitingForTheAgent(resource: AgentsResource.ToolsCatalog): StateFlow<Boolean>

    /**
     * The agents joined to [roomId] as the room says now, by Matrix id. A catalog read for the room that waits for its agent ends that wait
     * when the room shows the agent joined: newly, or already there in the room's first word. An agent whose Matrix id isn't known yet is woken
     * by any agent's join. A read that starts later asks what the room said last.
     */
    fun roomAgentsChanged(roomId: RoomId, joined: Set<UserId>)

    /** The room's tools screens closed: what the room said of its agents goes, so nobody reads a list no one updates. */
    fun roomAgentsUnwatched(roomId: RoomId)

    /**
     * Runs [block] with a wait that the agent of [resource] joining its room ends, half a second later, as it ends a catalog read's
     * ([roomAgentsChanged]): an arm the platform refused before the join (iOS's arm, `RoomKindWait`). It says nothing of joining: the form
     * that arms shows its own progress.
     */
    suspend fun <T> withAgentJoinWait(resource: AgentsResource.ToolsCatalog, block: suspend (wait: suspend (Duration) -> Unit) -> T): T

    /** The person unblocked someone. */
    fun blockRemoved(agentId: AgentId, contactId: String)

    fun visitorMessageRemoved(id: String)

    /** Removing it failed. */
    fun visitorMessageRestored(message: VisitorMessage)
}

/** Shows [resource] while the screen is started and [isVisible]. */
@Composable
fun <T : Any> AgentsStore.collectShown(resource: AgentsResource<T>, isVisible: Boolean = true): State<AgentsRead<T>> {
    if (isVisible) {
        LifecycleStartEffect(this, resource) {
            val shown = show(resource)
            onStopOrDispose { shown.close() }
        }
    }
    val read = remember(this, resource) { read(resource) }
    return read.collectAsState()
}

/**
 * Whether [userId] is one of the person's own agents, paused, read each time the screen starts, so a pause made elsewhere is seen on
 * return: only the owner is told (iOS `PresenceObservation`). `false` for a person and someone else's agent; `null` while it can't be
 * told yet (see [isPausedOrUnknown]).
 */
@Composable
fun AgentsStore.isOwnAgentPaused(userId: UserId?): Boolean? {
    val agent = userId?.takeIf { SpiralAgentId.kind(it.value) != null }
    LifecycleStartEffect(this, agent) {
        val shown = agent?.let { show(AgentsResource.Spaces) }
        onStopOrDispose { shown?.close() }
    }
    val ownership by remember(this, agent) { agent?.let(::ownership) ?: flowOf(null) }.collectAsState(initial = null)
    return if (agent == null) false else ownership.isPausedOrUnknown()
}

/**
 * Whether this is the person's own agent, paused: `null` while an answer is on its way, so a screen doesn't show it «online» for a moment
 * before «Paused». A read that failed can't say, and doesn't hold the agent's presence back: `false`.
 */
fun AgentOwnership?.isPausedOrUnknown(): Boolean? = when (this) {
    null -> null
    is AgentOwnership.Own -> card.isPaused
    AgentOwnership.SomeoneElses -> false
    is AgentOwnership.Unknown -> if (isReading) null else false
}
