/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.libraries.spirallinks.SpiralLinks

/**
 * What Share on the room's details hands over (W2, § 8, as iOS's `RoomDetailsScreenViewModel`): in a one-to-one chat the other person's
 * link, else the room's, by its alias on our server, then by its ID. Null for another server's room or person, and for a one-to-one chat
 * whose other member isn't known yet, which must never share the room itself: a room then has no Share; a one-to-one chat a disabled one
 * while its person loads (RoomDetailsView keeps the slot), and none once they are known to have no link.
 */
internal fun roomShareLink(state: RoomDetailsState, spiralLinks: SpiralLinks): String? {
    val route = when (val type = state.roomType) {
        is RoomDetailsType.Dm -> spiralLinks.userRoute(type.otherMember.userId.value)
        RoomDetailsType.Room -> if (state.isDm) null else spiralLinks.roomRoute(state.roomId.value, state.roomAlias?.value)
    }
    return route?.let(spiralLinks::webUrl)
}
