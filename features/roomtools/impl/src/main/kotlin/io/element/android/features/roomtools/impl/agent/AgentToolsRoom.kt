/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.agent

import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.features.roomtools.impl.common.publishRoomAgents
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * The chat of the agent's page as its tools screens see it (G3): looked up on this device once, the person's own copy of the room while
 * they are in it, else none. Without it a tool's people are named by their ids and nobody can be picked (iOS the same).
 */
internal class AgentToolsRoom(private val matrixClient: MatrixClient, roomId: RoomId) {
    private val joined = MutableStateFlow<BaseRoom?>(null)
    private val isLookedUp = MutableStateFlow(false)
    private val lookedUp = CompletableDeferred<BaseRoom?>()

    val toolsRoom = ToolsRoom(roomId, joined, isLookedUp)

    /**
     * Looks the room up, then, while the person is in it, tells [store] which agents it shows joined, as the chat's own tools do (lane A's
     * join wait): an agent that joins cuts its catalog's 503 wait short. Runs until the screens go, cancelling it; then the room goes, and
     * what it said of its agents.
     */
    suspend fun run(store: AgentsStore) {
        // Not cancelled half way: a room built while the screens went is still the one destroyed below
        val found = withContext(NonCancellable) { matrixClient.getRoom(toolsRoom.roomId) }
        val room = found?.takeIf { it.roomInfoFlow.value.currentUserMembership == CurrentUserMembership.JOINED }
        if (room == null) found?.destroy()
        joined.value = room
        isLookedUp.value = true
        lookedUp.complete(room)
        if (room == null) return
        try {
            currentCoroutineContext().ensureActive()
            publishRoomAgents(room, store)
        } finally {
            store.roomAgentsUnwatched(room.roomId)
            room.destroy()
        }
    }

    /** Whether members can be picked here: only in a chat the person is in. Waits for the lookup. */
    suspend fun canPickMembers(): Boolean = lookedUp.await() != null

    /** The member picker ([open]) in a chat the person is in; anywhere else, where to pick them, as a toast (iOS). */
    suspend fun openMembers(toastHelper: ToastHelper, open: () -> Unit) {
        if (canPickMembers()) open() else toastHelper.show(SpiralStrings.screen_agent_in_room_member_picker_unavailable)
    }
}
