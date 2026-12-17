/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/*
 * A group call's stage and strip (W7 § 4.9, § 9; iOS `groupVideoFocus` and `NativeCallPeopleSpotlight`).
 *
 * One rule holds the stage together: the call session owns who is staged. The person [GroupFocus] puts there (or the one a
 * screen reader holds there) is at once the derivation's `stagedUserId`, so their camera gets the top layer and every other
 * subscribed picture the lowest, and the person the screen and picture-in-picture put on the stage. Only the other people of
 * the roster can be staged: never an agent (agents are never tiles), never oneself.
 */

/** Who the stage can turn to: the other people, in the roster's order. */
fun focusCandidates(participants: List<CallParticipant>): List<String> =
    participants.filter { !it.isLocal && !it.isAgent }.map { it.userId }

/** One person's place in a group call: their picture, if any, else their face. */
data class GroupSeat(val participant: CallParticipant, val video: VideoSource?, val isStreamPaused: Boolean = false)

/** The stage and the strip under it (beside it in landscape). */
data class GroupStageLayout(val stage: GroupSeat?, val strip: List<GroupSeat>) {
    /** Somebody's camera or screen is on, ours included: the call shows pictures, else faces. */
    val hasVideo: Boolean get() = (listOfNotNull(stage) + strip).any { it.participant.isVideoEnabled }
}

/**
 * Lays out a group: the staged person on the stage (the first other person when nobody is, or they left; oneself when
 * alone), everyone else in the strip in the roster's order, oneself last. Agents sit nowhere.
 */
fun groupStage(participants: List<CallParticipant>, tiles: List<VideoTile>, stagedUserId: String?): GroupStageLayout {
    val tileByUser = tiles.associateBy { it.participant.userId }
    val people = participants.filter { !it.isAgent }.sortedBy { it.isLocal }.map { participant ->
        val tile = tileByUser[participant.userId]
        GroupSeat(participant, tile?.source, tile?.isStreamPaused == true)
    }
    val stage = people.firstOrNull { it.participant.userId == stagedUserId && !it.participant.isLocal } ?: people.firstOrNull()
    return GroupStageLayout(stage, people.filter { it !== stage })
}

/** What a seat says under the name (iOS `stateText`): the media path first, then a hold, then a reconnection. */
enum class SeatNote { CONNECTING, WAITING_FOR_KEYS, ON_HOLD, RECONNECTING }

val CallParticipant.note: SeatNote?
    get() = when {
        mediaState == CallParticipant.MediaState.CONNECTING -> SeatNote.CONNECTING
        mediaState == CallParticipant.MediaState.WAITING_FOR_KEYS -> SeatNote.WAITING_FOR_KEYS
        isOnHold -> SeatNote.ON_HOLD
        isReconnecting -> SeatNote.RECONNECTING
        else -> null
    }

/** A person without a display name (iOS `NativeCallFallbackName`): the user id's local part, its dashes as spaces, capitalised. */
fun fallbackName(userId: String): String {
    val localpart = userId.drop(1).substringBefore(':')
    if (localpart.isEmpty()) return userId
    return localpart.split('-').joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } }
}
