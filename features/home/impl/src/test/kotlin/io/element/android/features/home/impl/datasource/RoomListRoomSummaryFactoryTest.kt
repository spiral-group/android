/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.datasource

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.eventformatter.api.RoomLatestEventFormatter
import io.element.android.libraries.eventformatter.test.FakeRoomLatestEventFormatter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.room.aLocalLatestEvent
import io.element.android.libraries.matrix.test.room.aRemoteLatestEvent
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import org.junit.Test

class RoomListRoomSummaryFactoryTest {
    // AGENT-PLATFORM: W10 — only a direct room drops the sender; a two-person group names it
    @Test
    fun `a group with two members prefixes its preview with the sender`() {
        val formatter = FakeRoomLatestEventFormatter()
        val factory = aRoomListRoomSummaryFactory(roomLatestEventFormatter = formatter)

        factory.create(aRoomSummary(info = aRoomInfo(isDm = false, activeMembersCount = 2)))

        assertThat(formatter.lastIsDmRoom).isFalse()
    }

    @Test
    fun `a direct room does not prefix its preview with the sender`() {
        val formatter = FakeRoomLatestEventFormatter()
        val factory = aRoomListRoomSummaryFactory(roomLatestEventFormatter = formatter)

        factory.create(aRoomSummary(info = aRoomInfo(isDm = true, activeMembersCount = 2)))

        assertThat(formatter.lastIsDmRoom).isTrue()
    }

    @Test
    fun `a room with more than two members prefixes its preview with the sender`() {
        val formatter = FakeRoomLatestEventFormatter()
        val factory = aRoomListRoomSummaryFactory(roomLatestEventFormatter = formatter)

        factory.create(aRoomSummary(info = aRoomInfo(isDm = false, activeMembersCount = 3)))

        assertThat(formatter.lastIsDmRoom).isFalse()
    }

    // AGENT-PLATFORM: whether a room's call is shown is asked with everybody in it
    @Test
    fun `a room's summary carries who is in its call`() {
        val members = listOf(A_USER_ID, A_USER_ID_2)
        val summary = aRoomListRoomSummaryFactory().create(aRoomSummary(info = aRoomInfo(hasRoomCall = true, activeRoomCallParticipants = members)))
        assertThat(summary.callMembers).containsExactlyElementsIn(members).inOrder()
    }

    // AGENT-PLATFORM (1.0.5): a call's row draws Rust's answer; its words are the formatter's
    @Test
    fun `a call's row carries Rust's answer for it, a sending ring's too`() {
        val factory = aRoomListRoomSummaryFactory()
        val call = SpiralCall(SpiralCall.Outcome.Missed, SpiralCall.Kind.Voice, SpiralCall.Direction.Incoming, isMissed = true, ringsUntilMillis = null)
        assertThat(factory.create(aRoomSummary(latestEvent = aRemoteLatestEvent(spiralCall = call))).latestCall).isEqualTo(call)
        assertThat(factory.create(aRoomSummary(latestEvent = aLocalLatestEvent(isSending = true, spiralCall = call))).latestCall).isEqualTo(call)
        assertThat(factory.create(aRoomSummary(latestEvent = aRemoteLatestEvent())).latestCall).isNull()
    }
}

fun aRoomListRoomSummaryFactory(
    dateFormatter: DateFormatter = FakeDateFormatter { _, _, _ -> "Today" },
    roomLatestEventFormatter: RoomLatestEventFormatter = FakeRoomLatestEventFormatter(),
) = RoomListRoomSummaryFactory(
    dateFormatter = dateFormatter,
    roomLatestEventFormatter = roomLatestEventFormatter,
)
