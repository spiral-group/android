/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.runtime.Immutable
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.rules.AssistantChat
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.collections.immutable.ImmutableList

/** A row of Chats: Element's summary of the room, and what Spiral's row draws of it. */
@Immutable
data class ChatRowState(
    val summary: RoomListRoomSummary,
    val unread: ChatRowUnread,
    val isHighlighted: Boolean,
    /** The other person, or the agent, of a chat with one. */
    val dmUserId: UserId?,
    val isOnline: Boolean,
    /** The room's call has somebody to join, or this device is in it; one with nobody but an assistant in it is shown nowhere (`isCallShown`). */
    val isCallShown: Boolean,
    /** What an invite is to the person as far as their assistant goes; [AssistantInvite.None] for any other row. */
    val assistantInvite: AssistantInvite,
    /** Whose [soleAssistant] is, `null` when there is none or nothing was asked. */
    val assistantOwnership: AgentOwnership?,
    /** Who else is in a chat without heroes, as read when its sheet is open; `null` before, or when it can't be told. */
    val readOthers: ImmutableList<UserId>?,
) {
    val roomId: RoomId get() = summary.roomId
    val isMuted: Boolean get() = summary.isMuted
    val isAgent: Boolean = dmUserId != null && SpiralAgentId.kind(dmUserId.value) != null

    /** The person's own assistant's invite: it waits on top, with Start and nothing else (W10 § 5.7). */
    val isOwnAssistantInvite: Boolean get() = assistantInvite == AssistantInvite.Own

    /** Decline is offered only of an invite known not to be the person's assistant's, or that couldn't be told for a while. */
    val offersDecline: Boolean get() = assistantInvite.allowsDecline

    /** The one other side of a joined chat when it is an assistant: whose it is decides [offersLeave]. */
    val soleAssistant: UserId? = with(summary) {
        val others = when {
            displayType != RoomSummaryDisplayType.ROOM -> emptyList()
            heroes.isEmpty() -> readOthers ?: listOfNotNull(dmUserId)
            isDm || heroes.size == 1 -> heroes.map { UserId(it.id) }
            else -> emptyList()
        }
        AssistantChat.soleAssistant(others)
    }

    /**
     * The person's own assistant stays with their account, so its chat has no Leave (W10 § 7.4). Nor has an assistant's whose owner
     * isn't known, also after a failed read: a failed read is never «not mine». Nor a chat whose others aren't known: one with a name of
     * its own has no heroes, direct or not, and its row only learns [readOthers] when its sheet is open, unless it has more than two
     * members. A chat that was joined elsewhere
     * may not be marked as direct: one other side is enough. A group with an assistant in it is the person's to leave.
     */
    val offersLeave: Boolean = with(summary) {
        when {
            soleAssistant != null -> AssistantChat.offersLeave(assistantOwnership)
            heroes.isEmpty() -> when {
                readOthers != null -> !isDm || readOthers.none { it.isAssistant() }
                isDm -> dmUserId != null && !dmUserId.isAssistant()
                // More than the person and one other: no chat with one assistant
                else -> activeMembersCount > 2
            }
            isDm || heroes.size == 1 -> heroes.none { UserId(it.id).isAssistant() }
            else -> true
        }
    }

    /**
     * The call the preview line is about (1.0.5): only when the row says nothing else instead — not a room that moved, not a ring that
     * failed to send.
     */
    val callLine: SpiralCall? = summary.latestCall.takeUnless { summary.isTombstoned || summary.latestEvent is LatestEvent.Error }

    /**
     * The trailing call badge, of a call that is shown as one ([isCallShown]): a line that is the live call already leads with its icon (iOS:
     * the icon only at the start).
     */
    val showsCallBadge: Boolean = isCallShown && callLine?.outcome !is SpiralCall.Outcome.Running

    /** A direct invite whose sender isn't known may be the person's assistant's: nothing declines it. */
    val isDirectInviteWithoutSender: Boolean = summary.displayType == RoomSummaryDisplayType.INVITE && summary.isDirect && summary.inviteSender == null

    /** The candidate the watch is asked about, for an invite whose inviter's id is an assistant's. */
    val assistantInviteCandidate: AssistantInviteCandidate? = with(summary) {
        val inviter = inviteSender?.userId
        if (displayType == RoomSummaryDisplayType.INVITE && inviter != null && AssistantInvite.isCandidate(inviter.value, isDirect)) {
            AssistantInviteCandidate(roomId, inviter)
        } else {
            null
        }
    }
}

private fun UserId.isAssistant() = SpiralAgentId.kind(value) == SpiralAgentId.Kind.Assistant

internal fun RoomListRoomSummary.toChatRowState(
    isInviteSeen: Boolean,
    showAllActivity: Boolean,
    onlinePeople: Set<UserId>,
    isCallShown: Boolean,
): ChatRowState {
    val dmUserId = dmUserId()
    return ChatRowState(
        summary = this,
        unread = rowUnread(isInviteSeen = isInviteSeen, showAllActivity = showAllActivity),
        isHighlighted = isHighlighted(isInviteSeen),
        dmUserId = dmUserId,
        isOnline = dmUserId != null && dmUserId in onlinePeople && !isTombstoned,
        isCallShown = isCallShown,
        assistantInvite = AssistantInvite.None,
        assistantOwnership = null,
        readOthers = null,
    )
}

/** A direct room with two or more others in it is a group. An invite has no heroes: its other side is the one who invited. */
internal fun RoomListRoomSummary.dmUserId(): UserId? = when {
    !isDm -> null
    displayType == RoomSummaryDisplayType.INVITE -> inviteSender?.userId
    else -> heroes.singleOrNull()?.id?.let(::UserId)
}
