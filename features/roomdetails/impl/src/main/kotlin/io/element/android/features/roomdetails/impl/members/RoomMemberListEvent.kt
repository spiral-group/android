/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.members

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMember

sealed interface RoomMemberListEvent {
    data class ChangeSelectedSection(val section: SelectedSection) : RoomMemberListEvent
    data class RoomMemberSelected(val roomMember: RoomMember) : RoomMemberListEvent

    // AGENT-PLATFORM: read the members again after the first read failed with none cached (A16-2 § 4.2)
    data object Retry : RoomMemberListEvent

    // AGENT-PLATFORM: the members whose rows are on the screen now, whose presence is asked for (W10 § 7.2, § 7.5)
    data class VisibleMembersChanged(val userIds: Set<UserId>) : RoomMemberListEvent
}
