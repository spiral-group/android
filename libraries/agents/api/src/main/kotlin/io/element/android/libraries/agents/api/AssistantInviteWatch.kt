/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A pending direct invite from an assistant's id, as [AssistantInvite.isCandidate] says: whose assistant it is decides what it offers. */
data class AssistantInviteCandidate(val roomId: RoomId, val inviterId: UserId)

/**
 * Tells the person's own assistant's invite from any other (W5 § 12). One for the session: what it rechecked and how long an owner has
 * been unknown outlive a screen.
 */
interface AssistantInviteWatch {
    /**
     * The state of each of [candidates]. The agent spaces are shown while this is collected and there is a candidate, and asked again
     * when a collection starts with an owner that a failed read left unknown. A bound that ends emits by itself.
     */
    fun states(candidates: Flow<List<AssistantInviteCandidate>>): Flow<ImmutableMap<RoomId, AssistantInvite>>
}

/** The last word before a decline leaves the app; a decline that reaches the server can't be undone. */
interface AssistantInviteGuard {
    /** What the invite to [roomId] is now; one whose room can't be read is never [AssistantInvite.None]. */
    suspend fun check(roomId: RoomId): AssistantInvite
}

suspend fun AssistantInviteGuard.allowsDecline(roomId: RoomId): Boolean = check(roomId).allowsDecline

/** The last word before a chat with an assistant is left: the person's own assistant stays with their account (W10 § 7.4). */
interface AssistantChatGuard {
    /**
     * Whether the joined room [roomId] may be left. One whose one other side is an assistant may only when its owner is read to be not
     * the person; the agent spaces are read again for it, unless [readsAgain] is false because they just were. A room that can't be read,
     * or an owner that can't be told, says no.
     */
    suspend fun allowsLeave(roomId: RoomId, readsAgain: Boolean = true): Boolean

    /**
     * Whether [userId], not blocked now, may be blocked: a person may, an agent only when a complete read says it is someone else's
     * (W10 § 7.4; the operator, 2026-11-26). Not the person's own, nor one whose owner a failed read or the wait left unknown.
     */
    suspend fun allowsBlock(userId: UserId): Boolean

    /** Whether [userId] may be taken out of a room by a kick or a ban: as a Leave of their chat, the own assistant never. */
    suspend fun allowsRemove(userId: UserId): Boolean
}

/** How long an answer about an agent's owner is waited for before it counts as none. */
val ownerReadLimit: Duration = 15.seconds
