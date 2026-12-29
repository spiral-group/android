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
     * so that a re-invite that succeeded opens its room. Without [waitsForAnInvite], an «invite» answer is returned at once: a post's thread
     * only opens the invite for the person's accept, which needs nothing from the sync (iOS `postThreadDM`); a «joined» one still waits, as
     * the room has to be on the device to be written in. The answer is recorded for every screen even when the caller stopped waiting.
     */
    suspend fun reinvite(agentId: AgentId, deadline: MessageDeadline, waitsForAnInvite: Boolean): OwnerDmReinviteResult
}

sealed interface OwnerDmReinviteResult {
    /**
     * The room to open, [membership] as the platform answered it: [OwnerDmMembership.Invited] is an invite the person is to accept even
     * while the sync hasn't brought it, as iOS's `deadline.reinvite` (the slow connection of `RELEASE-1.0.5.md`).
     */
    data class Room(val roomId: RoomId, val membership: OwnerDmMembership) : OwnerDmReinviteResult

    /**
     * Nothing to open; [messageResId] says why, in iOS's words. [canRetry] is false where a retry now can't help: a paused agent, the
     * platform's minute between new chats, a homeserver's refusal.
     */
    data class Failed(@StringRes val messageResId: Int, val canRetry: Boolean) : OwnerDmReinviteResult
}
