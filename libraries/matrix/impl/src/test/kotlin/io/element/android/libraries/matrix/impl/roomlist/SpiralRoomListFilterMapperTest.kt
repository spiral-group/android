/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.roomlist

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import org.junit.Test
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind.All
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind.Any
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind.DeduplicateVersions
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind.Invite
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind.NonLeft
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind.NonSpace

class SpiralRoomListFilterMapperTest {
    @Test
    fun `no list has spaces, their invites neither`() {
        assertThat(RoomListFilterMapper.toRustFilter(RoomListFilter.Invite)).isEqualTo(
            All(
                listOf(
                    Any(listOf(All(listOf(NonSpace, NonLeft)))),
                    DeduplicateVersions,
                    Invite,
                )
            )
        )
    }
}
