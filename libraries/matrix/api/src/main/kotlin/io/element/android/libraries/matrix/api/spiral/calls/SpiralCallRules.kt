/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent

/**
 * Rust's call rules, the same for iOS and Android (`spiralCallOfContent`, `spiralCallMediaIsUnencrypted`, `spiralCallStartRings`);
 * the app adds none.
 */
interface SpiralCallRules {
    /**
     * The chat's call tile: what [content] amounts to for its [sender] and the [ownUserId], in a room that [isDm] now (a DM an assistant
     * joined is no DM anymore). [ringTsMillis] is the item's timestamp, a local echo's too; [sendFailed] says the send queue gave up on
     * it. Null for an ID that isn't one.
     *
     * My own call reads as ringing for as long as its ring rings, by this device's clock, and someone else's isn't missed until then;
     * [SpiralCall.ringsUntilMillis] says until when, and nothing calls back then: ask again.
     */
    fun callOf(
        sender: UserId,
        ownUserId: UserId,
        isDm: Boolean,
        ringTsMillis: Long,
        sendFailed: Boolean,
        content: CallNotifyContent,
    ): SpiralCall?

    /**
     * Whether a track declared [isTrackEncrypted] counts as unencrypted media in a call whose encryption is [isCallEncrypted]
     * (`spiral_call_media_is_unencrypted`): such media is refused, audio and video alike. Pass [isCallEncrypted] true until it is known.
     */
    fun isMediaUnencrypted(isCallEncrypted: Boolean, isTrackEncrypted: Boolean): Boolean

    /**
     * Whether a start of [ownUserId] rings the room, or joins the call already there (`spiral_call_start_rings`). [participants] are the
     * users of the call's memberships, a user once per device, unfiltered: Rust says who counts. Empty when the room has no call, null
     * when they couldn't be read or weren't.
     */
    fun startRings(isAnswer: Boolean, participants: List<UserId>?, ownUserId: UserId): Boolean
}

/**
 * Whether the room has a call that a start of [ownUserId] joins; false when it would ring instead, over no call or over one with nobody
 * to join, so that a call button says what its tap does (D12, operator 2026-12-22).
 *
 * The members are the room info's, which this device holds: a member of the call who isn't joined to the room is left out of them, as
 * the start leaves them out of its own read ([io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession.memberships]).
 */
fun SpiralCallRules.isCallToJoin(roomInfo: RoomInfo, ownUserId: UserId): Boolean =
    isCallToJoin(roomInfo.hasRoomCall, roomInfo.activeRoomCallParticipants, ownUserId)

private fun SpiralCallRules.isCallToJoin(hasRoomCall: Boolean, participants: List<UserId>, ownUserId: UserId): Boolean =
    hasRoomCall && !startRings(isAnswer = false, participants = participants, ownUserId = ownUserId)

/**
 * Whether the room's call is shown as one: there is somebody to join, or this device is in it, whoever else is (one's own assistant
 * alone, say). Every call button, the place kept for one, and the chat list's badge go by this answer.
 */
fun SpiralCallRules.isCallShown(roomInfo: RoomInfo, ownUserId: UserId, isThisDeviceInCall: Boolean): Boolean =
    isCallShown(roomInfo.hasRoomCall, roomInfo.activeRoomCallParticipants, ownUserId, isThisDeviceInCall)

/** The same of a room known by its call alone: [participants] are its room info's. */
fun SpiralCallRules.isCallShown(hasRoomCall: Boolean, participants: List<UserId>, ownUserId: UserId, isThisDeviceInCall: Boolean): Boolean =
    hasRoomCall && (isThisDeviceInCall || isCallToJoin(hasRoomCall, participants, ownUserId))
