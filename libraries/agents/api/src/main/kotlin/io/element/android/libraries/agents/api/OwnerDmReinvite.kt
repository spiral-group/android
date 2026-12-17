/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import androidx.annotation.StringRes
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.RoomId

/**
 * The one re-invite of the person into their own agent's DM, for every Message that finds no chat to open, and for Message on the
 * agent's page or a profile while a read says the person can't be reached there, whatever other chat with the agent the device holds
 * (iOS `CommonFlowParameters.inviteOwnerToAgentDM`; `DECISIONS.md` 2026-11-30). Nothing is created or joined here (ADR-0017).
 */
fun interface OwnerDmReinvite {
    /**
     * The platform invites the person back (`POST /agents/{id}/owner-dm/invite`); the room it answers is returned once the sync brought it
     * in the membership the platform said, or once its share of Message's [deadline] is up, half the time left after the platform answered,
     * so that a re-invite that succeeded opens its room. The answer is recorded for every screen even when the caller stopped waiting.
     */
    suspend fun reinvite(agentId: AgentId, deadline: MessageDeadline): OwnerDmReinviteResult
}

sealed interface OwnerDmReinviteResult {
    data class Room(val roomId: RoomId) : OwnerDmReinviteResult

    /**
     * Nothing to open; [messageResId] says why, in iOS's words. [canRetry] is false where a retry now can't help: a paused agent, the
     * platform's minute between new chats, a homeserver's refusal.
     */
    data class Failed(@StringRes val messageResId: Int, val canRetry: Boolean) : OwnerDmReinviteResult
}
