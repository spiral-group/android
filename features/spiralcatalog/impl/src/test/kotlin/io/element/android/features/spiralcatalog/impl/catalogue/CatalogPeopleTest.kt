/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.test.room.aRoomMember
import org.junit.Test

/** The review's I7a defect 5: a roster of one or none is a roster not loaded yet, as `SpiralPostMembers` reads it: the index's order. */
class CatalogPeopleTest {
    @Test
    fun `members not loaded, none, or only the person are unknown`() {
        assertThat(catalogPeople(null)).isNull()
        assertThat(catalogPeople(emptyList())).isNull()
        assertThat(catalogPeople(listOf(aRoomMember(UserId("@me:server.org"))))).isNull()
    }

    @Test
    fun `joined people count, agents and those who left aside`() {
        val members = listOf(
            aRoomMember(UserId("@me:server.org")),
            aRoomMember(UserId("@bob:server.org")),
            aRoomMember(UserId("@assistant-mira:server.org")),
            aRoomMember(UserId("@carol:server.org"), membership = RoomMembershipState.LEAVE),
        )

        assertThat(catalogPeople(members)).isEqualTo(2)
        // An agent beside the person is still a roster of one
        assertThat(catalogPeople(members.filter { it.userId.value != "@bob:server.org" })).isNull()
    }
}
