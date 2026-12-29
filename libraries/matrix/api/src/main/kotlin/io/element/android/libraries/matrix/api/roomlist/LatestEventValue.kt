/*
 * Copyright (c) 2025 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.api.roomlist

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails

sealed interface LatestEventValue {
    data object None : LatestEventValue
    data class Remote(
        val timestamp: Long,
        val content: EventContent,
        val senderId: UserId,
        val senderProfile: ProfileDetails,
        val isOwn: Boolean,
        // AGENT-PLATFORM: the timeline's row for an agent's tools change, which the room list draws instead of the event
        val spiralRow: SpiralLatestEventRow? = null,
        // AGENT-PLATFORM: a post's move, as the SDK words it for the room list
        val spiralMoveLine: SpiralMoveLine? = null,
        // AGENT-PLATFORM: a call, as Rust says it went (`Room.spiralLatestCall`); null when the event is no call or Rust has no answer
        val spiralCall: SpiralCall? = null,
    ) : LatestEventValue

    data class Local(
        val timestamp: Long,
        val content: EventContent,
        val senderId: UserId,
        val senderProfile: ProfileDetails,
        val isSending: Boolean,
        // AGENT-PLATFORM: my own ring, still sending, as Rust says it goes (`Room.spiralLatestCall`)
        val spiralCall: SpiralCall? = null,
    ) : LatestEventValue

    data class RoomInvite(
        val inviterId: UserId?,
        val invitedProfile: ProfileDetails,
    ) : LatestEventValue
}
