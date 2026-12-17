/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.roomlist

import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.roomlist.SpiralMoveLine
import io.element.android.libraries.matrix.api.roomlist.SpiralMoveSender
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.impl.room.RoomInfoMapper
import io.element.android.libraries.matrix.impl.spiral.SpiralStringsLanguage
import io.element.android.libraries.matrix.impl.spiral.tools.toRow
import io.element.android.libraries.matrix.impl.timeline.item.event.TimelineEventContentMapper
import io.element.android.libraries.matrix.impl.timeline.item.event.map
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.use
import uniffi.matrix_sdk_ui.LatestEventValueLocalState
import org.matrix.rustcomponents.sdk.LatestEventValue as RustLatestEventValue

class RoomSummaryFactory(
    // AGENT-PLATFORM: the language a post's move line is worded in
    private val language: SpiralStringsLanguage,
    private val contentMapper: TimelineEventContentMapper = TimelineEventContentMapper(),
    private val roomInfoMapper: RoomInfoMapper = RoomInfoMapper(),
) {
    suspend fun create(room: Room): RoomSummary {
        val roomInfo = room.roomInfo().let(roomInfoMapper::map)
        val latestEvent = room.latestEvent().use { event ->
            when (event) {
                is RustLatestEventValue.None -> LatestEventValue.None
                is RustLatestEventValue.Local -> when (event.state) {
                    LatestEventValueLocalState.IS_SENDING,
                    LatestEventValueLocalState.CANNOT_BE_SENT -> LatestEventValue.Local(
                        timestamp = event.timestamp.toLong(),
                        content = contentMapper.map(event.content),
                        isSending = event.state == LatestEventValueLocalState.IS_SENDING,
                        senderId = UserId(event.sender),
                        senderProfile = event.profile.map(),
                    )
                    // This is the same as a remote event, we just haven't received the local -> remote update yet
                    LatestEventValueLocalState.HAS_BEEN_SENT -> LatestEventValue.Remote(
                        timestamp = event.timestamp.toLong(),
                        content = contentMapper.map(event.content),
                        senderId = UserId(event.sender),
                        senderProfile = event.profile.map(),
                        isOwn = true,
                    )
                }
                is RustLatestEventValue.Remote -> {
                    val content = contentMapper.map(event.content)
                    LatestEventValue.Remote(
                        timestamp = event.timestamp.toLong(),
                        content = content,
                        senderId = UserId(event.sender),
                        senderProfile = event.profile.map(),
                        isOwn = event.isOwn,
                        // AGENT-PLATFORM: an agent's tools change reads as its timeline row (the SDK's, spiral.14; one read, spiral.23)
                        spiralRow = room.spiralLatestToolsRow(content, event.timestamp, event.sender),
                        // AGENT-PLATFORM: a post's move reads as the SDK's line of it (spiral.19)
                        spiralMoveLine = room.spiralLatestMoveLine(content),
                    )
                }
                is RustLatestEventValue.RemoteInvite -> LatestEventValue.RoomInvite(
                    timestamp = event.timestamp.toLong(),
                    inviterId = event.inviter?.let(::UserId),
                    invitedProfile = event.inviterProfile.map(),
                )
            }
        }
        return RoomSummary(
            info = roomInfo,
            latestEvent = latestEvent,
        )
    }

    // AGENT-PLATFORM: asked only for an event Element has no content for, as a post's action is; the SDK answers null for any other
    private suspend fun Room.spiralLatestMoveLine(content: EventContent): SpiralMoveLine? =
        if (content is UnknownContent) {
            spiralLatestMoveLine(language.current())?.let { move ->
                SpiralMoveLine(
                    line = move.line,
                    sender = move.sender?.let { SpiralMoveSender(UserId(it.userId), it.displayName, it.isOwn) },
                )
            }
        } else {
            null
        }

    /**
     * AGENT-PLATFORM: asked only where the SDK has a row, a `com.spiral.tools` state event. The SDK reads the row with the event it was
     * decided for in one read (`spiralLatestToolsRowWithEvent`, spiral.23). The row names no agent of its own: its actor is the sender
     * of `latestEvent()`'s event, so it is drawn only for that same event, known by its time and sender together (`latestEvent()` has no
     * id; spiral.25): two agents' tools changes in the same millisecond are told apart. A row under another time or sender is a newer
     * event, perhaps another agent's: the line stays the latest event's own until the next room list diff brings it (as iOS).
     */
    private fun Room.spiralLatestToolsRow(content: EventContent, timestamp: ULong, sender: String) =
        if (content is StateContent && content.content == OtherState.Custom(RoomToolsRules.STATE_TYPE)) {
            spiralLatestToolsRowWithEvent()?.takeIf { it.timestamp == timestamp && it.sender == sender }?.row?.toRow()
        } else {
            null
        }
}
