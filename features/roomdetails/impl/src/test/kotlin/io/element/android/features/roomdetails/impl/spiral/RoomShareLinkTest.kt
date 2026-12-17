/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.libraries.matrix.api.core.RoomAlias
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spirallinks.SpiralLinks
import org.junit.Test

/** W2, § 8: what Share on the room's details hands over. */
class RoomShareLinkTest {
    private val links = SpiralLinks("spiral.md")
    private val roomId = RoomId("!PGBmctdJNFwoAOHtvM:spiral.md")

    @Test
    fun `a room shares its alias on our server, else its ID`() {
        assertThat(roomShareLink(aRoomDetailsState(roomId = roomId, roomAlias = RoomAlias("#general:spiral.md")), links))
            .isEqualTo("https://spiral.md/c/general")
        assertThat(roomShareLink(aRoomDetailsState(roomId = roomId, roomAlias = RoomAlias("#room:matrix.org")), links))
            .isEqualTo("https://spiral.md/!PGBmctdJNFwoAOHtvM")
        assertThat(roomShareLink(aRoomDetailsState(roomId = roomId, roomAlias = null), links))
            .isEqualTo("https://spiral.md/!PGBmctdJNFwoAOHtvM")
    }

    @Test
    fun `another server's room has nothing to share`() {
        assertThat(roomShareLink(aRoomDetailsState(roomId = RoomId("!abc:matrix.org"), roomAlias = null), links)).isNull()
    }

    @Test
    fun `a one-to-one chat shares the other person's link, never its own`() {
        val dm = aRoomDetailsState(
            roomId = roomId,
            roomAlias = RoomAlias("#general:spiral.md"),
            roomType = RoomDetailsType.Dm(aDmRoomMember(userId = UserId("@daniel:spiral.md"))),
        )
        assertThat(roomShareLink(dm, links)).isEqualTo("https://spiral.md/@daniel")
    }

    @Test
    fun `a one-to-one chat with another server's person has nothing to share`() {
        val dm = aRoomDetailsState(roomId = roomId, roomType = RoomDetailsType.Dm(aDmRoomMember(userId = UserId("@daniel:matrix.org"))))
        assertThat(roomShareLink(dm, links)).isNull()
    }

    @Test
    fun `before the other member is known, a one-to-one chat shares nothing`() {
        val loading = aRoomDetailsState(roomId = roomId, roomAlias = null, roomType = RoomDetailsType.Room, isDm = true)
        assertThat(roomShareLink(loading, links)).isNull()
    }
}
