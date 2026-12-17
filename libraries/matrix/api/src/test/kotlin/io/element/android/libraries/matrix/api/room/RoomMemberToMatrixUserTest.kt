/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.matrix.test.room.aRoomMember
import org.junit.Test

/** A banned member's profile is hidden, its status included, as iOS's RoomMembersListScreenMemberCell has it; others keep theirs. */
class RoomMemberToMatrixUserTest {
    private val status = DisplayedStatus.UserSet(UserStatus(emoji = "👑", text = "In charge"))

    private fun aMember(membership: RoomMembershipState) = aRoomMember(
        userId = UserId("@fake:server.org"),
        displayName = "President",
        avatarUrl = "mxc://server.org/avatar",
        membership = membership,
        displayedStatus = status,
    )

    @Test
    fun `a banned member shows only the Matrix ID`() {
        val user = aMember(RoomMembershipState.BAN).toMatrixUser()

        assertThat(user.userId).isEqualTo(UserId("@fake:server.org"))
        assertThat(user.displayName).isNull()
        assertThat(user.avatarUrl).isNull()
        assertThat(user.displayedStatus).isNull()
    }

    @Test
    fun `a joined member keeps the name, avatar and status`() {
        val user = aMember(RoomMembershipState.JOIN).toMatrixUser()

        assertThat(user.displayName).isEqualTo("President")
        assertThat(user.avatarUrl).isEqualTo("mxc://server.org/avatar")
        assertThat(user.displayedStatus).isEqualTo(status)
    }
}
