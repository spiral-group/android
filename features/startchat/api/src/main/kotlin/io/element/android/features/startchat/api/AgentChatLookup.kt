/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.startchat.api

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * The person's chat with one of this platform's agents as «Message» finds it, before anything would create one (W5 § 4; iOS
 * `OwnAgentDM.roomToOpen`): under one deadline, the platform's re-invite of the person into their own agent's DM included. [StartDMAction]
 * opens what it answers; a post's thread starts in it (iOS `OwnAgentDM.postThreadDM`). Nothing is created or joined here (ADR-0017).
 */
fun interface AgentChatLookup {
    /**
     * `null` when [agent] is not this platform's agent, or is someone else's: a chat with it is found or started as with a person. With
     * [waitsForAnInvite], the room the platform has just invited the person to is waited for on the device, for Message to open it; a
     * post's thread, which only opens the invite for the person's accept, takes the platform's answer at once (iOS `postThreadDM`).
     */
    suspend fun find(agent: UserId, waitsForAnInvite: Boolean): AgentChatAnswer?
}

/** What [AgentChatLookup] found. */
sealed interface AgentChatAnswer {
    /**
     * The chat to open. [isPlatformInvite]: the platform has just invited the person to it, so it is an invite for the person to accept
     * even while the sync hasn't brought it yet (iOS `deadline.reinvite`).
     */
    data class Open(val roomId: RoomId, val isPlatformInvite: Boolean = false) : AgentChatAnswer

    /**
     * Nothing to open; [error] says why: [AgentChatNotGivenBackException] in the person's words, with whether a retry can help, or the
     * impl's `AgentChatNotCreatedException` for an agent whose owner can't be told, whose chat only the server makes.
     */
    data class Failed(val error: Exception) : AgentChatAnswer
}
