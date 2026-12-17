/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ActivityTarget
import io.element.android.features.agents.impl.common.RoomOnDevice
import io.element.android.features.agents.impl.common.rememberRoomsOnDeviceOrNull
import io.element.android.features.agents.impl.common.toActivityListState
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where a row of the activity goes. */
interface AgentActivityNavigator {
    fun openApproval(id: ApprovalId)

    /** A chat this device has joined. */
    fun openRoom(roomId: RoomId)
}

/**
 * One agent's activity (W5 § 8), read through the store: what was shown stays when a later read fails, and a failed first read is an
 * error with Retry, never «nothing yet». A row opens its card, which reads itself, or its chat; it says no outcome the server didn't.
 */
@AssistedInject
class AgentActivityPresenter(
    @Assisted private val agentId: AgentId,
    @Assisted private val initialFilter: ActivityFilter,
    @Assisted private val navigator: AgentActivityNavigator,
    private val store: AgentsStore,
    private val matrixClient: MatrixClient,
    private val systemClock: SystemClock,
) : Presenter<AgentActivityState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId, initialFilter: ActivityFilter, navigator: AgentActivityNavigator): AgentActivityPresenter
    }

    @Composable
    override fun present(): AgentActivityState {
        val coroutineScope = rememberCoroutineScope()
        var filter by rememberSaveable { mutableStateOf(initialFilter) }
        val resource = remember(filter) { AgentsResource.Activity(agentId, filter) }
        val activity by store.collectShown(resource)
        val line by store.syncLine.collectAsState()
        // A row names its chat by this device's list: the rows wait for it, rather than change under the person
        val roomsOnDevice = rememberRoomsOnDeviceOrNull(matrixClient)
        // Not for ever: a list that never comes names the chats «A conversation»
        val hasWaitedForRooms by produceState(false) {
            delay(ROOMS_WAIT)
            value = true
        }
        val rooms = roomsOnDevice ?: emptyMap<String, RoomOnDevice>().takeIf { hasWaitedForRooms }
        val now by produceState(now()) {
            while (true) {
                delay(CLOCK_TICK)
                value = now()
            }
        }
        // What the presenter knows of a next page of this filter
        var more by remember(filter) { mutableStateOf<LoadMore?>(null) }

        LaunchedEffect(resource) { store.refresh(resource) }

        fun loadMore() = coroutineScope.launch {
            if (more == LoadMore.Loading) return@launch
            more = LoadMore.Loading
            more = when (store.loadMore(resource)) {
                is AgentsResult.Success -> null
                is AgentsResult.Failure -> LoadMore.Failed
            }
        }

        fun handleEvent(event: AgentActivityEvent) {
            when (event) {
                is AgentActivityEvent.SelectFilter -> filter = event.filter
                AgentActivityEvent.LoadMore -> loadMore()
                AgentActivityEvent.Retry -> coroutineScope.launch { store.reread(resource) }
                is AgentActivityEvent.SelectItem -> when (val target = event.item.opens) {
                    is ActivityTarget.Approval -> navigator.openApproval(target.id)
                    is ActivityTarget.Room -> navigator.openRoom(target.roomId)
                    null -> Unit
                }
            }
        }

        val list = when {
            // A failure is said at once, whatever the room list
            activity is AgentsRead.Failed -> ActivityListState.Failed
            rooms == null -> ActivityListState.Loading
            else -> activity.toActivityListState(more, spaces = null, rooms = rooms, withAgentNames = false, targetOf = { it.target(rooms) })
        }
        return AgentActivityState(
            filter = filter,
            list = list,
            now = now,
            line = line,
            eventSink = ::handleEvent,
        )
    }

    private fun now(): Instant = Instant.fromEpochMilliseconds(systemClock.epochMillis())
}

/** Its card when it has one; else its chat when this device is in it; else nothing (W5 § 8). */
internal fun ActivityRow.target(rooms: Map<String, RoomOnDevice>): ActivityTarget? {
    approvalId?.let { return ActivityTarget.Approval(it) }
    val room = roomId?.takeIf { MatrixPatterns.isRoomId(it) && rooms[it]?.isJoined == true } ?: return null
    return ActivityTarget.Room(RoomId(room))
}

private val CLOCK_TICK = 30.seconds

/** How long rows wait for this device's room list to name their chats. */
private val ROOMS_WAIT = 2.seconds
