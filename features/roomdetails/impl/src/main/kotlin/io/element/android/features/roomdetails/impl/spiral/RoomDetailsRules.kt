/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.history.RoomHistoryVisibility
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/**
 * Whose agent the one other side of a direct chat is (W10 § 7.2). [Reading]: an agent whose owner is still being read; its slots are
 * placeholders until the answer. A failed read is [None]: never «mine» (AD63).
 */
sealed interface OwnAgentSlot {
    data object None : OwnAgentSlot

    data object Reading : OwnAgentSlot

    data class Own(val agentId: AgentId, val userId: UserId) : OwnAgentSlot
}

/** The round actions under the hero, in their order. */
enum class RoomAction {
    /** A call is on, with somebody to join: one Join instead of the two call buttons. Enabled only with the right to join. */
    Join,
    Call,
    Video,

    /**
     * The call slots of a direct chat whose call state isn't read yet (ANDROID-PLAN K3): Join when the room has a call to join, else Call
     * and Video, drawn disabled, so that nothing moves when the state comes.
     */
    JoinWaiting,
    CallWaiting,
    VideoWaiting,

    /** The sound slot, whose mode isn't read yet: Mute, disabled, so that nothing moves when the mode comes. */
    MuteWaiting,
    Mute,
    Unmute,

    /** The sound slot of a chat with an agent whose owner is still being read: Settings or Mute will stand there. */
    Placeholder,

    /** The person's own agent: its page, in Mute's place; Mute moves into More. */
    AgentSettings,

    /** Groups only, never a direct chat (AD64). Always drawn in a group, enabled only with the right to invite. */
    Invite,
    More,
}

/** A direct chat's one other side, from its member once read, else from its heroes, which the first frame has; `null` in a group. */
fun directChatOther(details: RoomDetailsState): UserId? = when (val type = details.roomType) {
    is RoomDetailsType.Dm -> type.otherMember.userId
    RoomDetailsType.Room -> details.heroes.singleOrNull()?.userId?.takeIf { details.isDm }
}

/** A direct chat with an agent, from its first frame: its sound slot may become the agent's Settings. */
fun isAgentChat(details: RoomDetailsState): Boolean = directChatOther(details)?.let { SpiralAgentId.kind(it.value) } != null

/**
 * The action row (W10 § 7.2): calls as the call's state says, the sound slot, Invite in a group, More. Every slot that depends on a read
 * is there from the first frame, so the row never reflows.
 *
 * `isMuted`: `null`: the room's notification mode isn't read yet. `isCallStateKnown` ([isCallStateKnown]): false while the right to
 * call (and whether calls are on) is still read, when a chat keeps its call slots, as [isCallShown] says they will be: Join over
 * a call with somebody to join or with this device in it, the two call buttons otherwise.
 */
fun roomActions(
    isDm: Boolean,
    ownAgent: OwnAgentSlot,
    callState: RoomCallState,
    isMuted: Boolean?,
    isCallStateKnown: Boolean = true,
    isCallShown: Boolean = false,
): List<RoomAction> = buildList {
    when {
        callState is RoomCallState.OnGoing -> add(RoomAction.Join)
        callState is RoomCallState.StandBy && callState.canStartCall -> {
            add(RoomAction.Call)
            add(RoomAction.Video)
        }
        // A group's call slots are kept as a direct chat's (K4)
        !isCallStateKnown && isCallShown -> add(RoomAction.JoinWaiting)
        !isCallStateKnown -> {
            add(RoomAction.CallWaiting)
            add(RoomAction.VideoWaiting)
        }
    }
    add(
        when (ownAgent) {
            OwnAgentSlot.Reading -> RoomAction.Placeholder
            is OwnAgentSlot.Own -> RoomAction.AgentSettings
            OwnAgentSlot.None -> when (isMuted) {
                null -> RoomAction.MuteWaiting
                true -> RoomAction.Unmute
                false -> RoomAction.Mute
            }
        }
    )
    if (!isDm) add(RoomAction.Invite)
    add(RoomAction.More)
}

/**
 * Whether the call's state can be drawn as it is, or the call slots still hold their places (ANDROID-PLAN K3). The page reads the right to
 * call itself, in a read of its own beside the call state's: either may land first, so a call state that says no call can start while
 * the right and the other side are there is one whose own read hasn't landed yet, and the slots wait for it rather than leave the row
 * and come back.
 *
 * `canCall`: the own user's right to call in the room, `null` until read; a failed read is no right. `isEmptyDm`: a direct chat the
 * other side has left, where no call can start whatever the right.
 */
fun isCallStateKnown(callState: RoomCallState, canCall: Boolean?, isEmptyDm: Boolean): Boolean = when {
    canCall == null || callState == RoomCallState.Unavailable -> false
    callState is RoomCallState.StandBy && !callState.canStartCall -> !canCall || isEmptyDm
    else -> true
}

/**
 * Whether the call slots wait only for the call presenter to agree with the page's own read: the page has the right to call, the other
 * side is there, and the call's state still says no call can start. Both read the same power levels, so the call presenter's read is on
 * its way, or failed; a failed read is no right there, and nothing reads it again until the power levels change.
 */
fun awaitsCallPresenter(callState: RoomCallState, canCall: Boolean?, isEmptyDm: Boolean): Boolean =
    callState is RoomCallState.StandBy && !callState.canStartCall && canCall == true && !isEmptyDm

/**
 * The call's state the action row draws. Once the page has waited for the call presenter long enough ([hasWaitedForCallPresenter]), the
 * page's own read answers for it, so the reserved slots become Call and Video in their places instead of waiting until the page reopens.
 */
fun drawnCallState(callState: RoomCallState, canCall: Boolean?, isEmptyDm: Boolean, hasWaitedForCallPresenter: Boolean): RoomCallState =
    if (hasWaitedForCallPresenter && callState is RoomCallState.StandBy && awaitsCallPresenter(callState, canCall, isEmptyDm)) {
        callState.copy(canStartCall = true)
    } else {
        callState
    }

/** One thing the page says about a room's security, as a quiet row (iOS `SpiralProfileSecurityFact`). */
enum class SecurityFact {
    /** Whether the room is encrypted isn't known yet: a placeholder of the encrypted row's size, the likelier answer. */
    EncryptionWaiting,
    Encrypted,
    NotEncrypted,
    Public,
    HistoryHidden,
    HistoryShared,
    HistoryWorldReadable,
}

/**
 * The security facts, in order: encryption, a public room, what new members see. A direct chat has no new members, so no history fact;
 * history is said only of an encrypted room, as Element's badges did. While encryption isn't known, the likelier answer's rows hold the
 * places: its placeholder, and the history fact.
 *
 * `isEncrypted`: `null`: not known yet.
 */
fun securityFacts(isEncrypted: Boolean?, isPublic: Boolean, isDm: Boolean, history: RoomHistoryVisibility): List<SecurityFact> = buildList {
    add(
        when (isEncrypted) {
            null -> SecurityFact.EncryptionWaiting
            true -> SecurityFact.Encrypted
            false -> SecurityFact.NotEncrypted
        }
    )
    if (isPublic) add(SecurityFact.Public)
    if (!isDm && isEncrypted != false) {
        when (history) {
            RoomHistoryVisibility.Invited, RoomHistoryVisibility.Joined -> add(SecurityFact.HistoryHidden)
            RoomHistoryVisibility.Shared -> add(SecurityFact.HistoryShared)
            RoomHistoryVisibility.WorldReadable -> add(SecurityFact.HistoryWorldReadable)
            is RoomHistoryVisibility.Custom -> Unit
        }
    }
}

/** A row whose presence depends on a read: [Waiting] holds its place, disabled, until the answer. */
enum class EndRow { Hidden, Waiting, Shown }

/** The page's red rows. Block is the direct chat's; Report the group's; Leave by W10 § 7.4. */
data class RoomEnd(val block: EndRow, val report: EndRow, val leave: EndRow)

/**
 * `isDmMemberLoading`: a direct chat whose other member is still being read.
 * `canReportRoom`: `null`: the server's answer hasn't come.
 * `offersLeave`: Leave as W10 § 7.4 says, from what is known.
 * `isLeaveReading`: the answer Leave waits for (the owner of the chat's one assistant) is still being read.
 */
fun roomEnd(
    isDm: Boolean,
    isDmMemberLoading: Boolean,
    hasDmMember: Boolean,
    canReportRoom: Boolean?,
    offersLeave: Boolean,
    isLeaveReading: Boolean,
): RoomEnd = RoomEnd(
    block = when {
        !isDm -> EndRow.Hidden
        hasDmMember -> EndRow.Shown
        isDmMemberLoading -> EndRow.Waiting
        else -> EndRow.Hidden
    },
    report = when {
        isDm -> EndRow.Hidden
        canReportRoom == null -> EndRow.Waiting
        canReportRoom -> EndRow.Shown
        else -> EndRow.Hidden
    },
    leave = when {
        offersLeave -> EndRow.Shown
        isDmMemberLoading || isLeaveReading -> EndRow.Waiting
        else -> EndRow.Hidden
    },
)
