/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.room.StateEventType
import io.element.android.libraries.matrix.api.room.join.JoinRule
import org.junit.Test
import uniffi.matrix_sdk_ui.TimelineEventCondition
import uniffi.matrix_sdk_ui.TimelineEventFilter

class SpiralTimelineEventFilterFactoryTest {
    private val upstream = RustTimelineEventFilterFactory()
    private val sut = SpiralTimelineEventFilterFactory()

    @Test
    fun `custom state and leaves are let through, and pin changes are not`() {
        val excludedTypes = listOf(StateEventType.RoomPowerLevels)
        assertThat(upstream.create(JoinRule.Public, isEncrypted = false, excludedTypes).conditions())
            .containsExactly("custom", "RoomPowerLevels", "JOIN", "LEAVE", "profile")
        assertThat(sut.create(JoinRule.Public, isEncrypted = false, excludedTypes).conditions())
            .containsExactly("RoomPowerLevels", "RoomPinnedEvents", "JOIN", "profile")
    }

    @Test
    fun `with nothing else to exclude only pin changes are`() {
        assertThat(sut.create(JoinRule.Invite, isEncrypted = true, emptyList()).conditions()).containsExactly("RoomPinnedEvents")
    }

    // By name: the equality of an event type is native
    private fun TimelineEventFilter?.conditions() = (this as TimelineEventFilter.Exclude).v1.map {
        when (it) {
            is TimelineEventCondition.EventType -> it.v1.javaClass.simpleName
            is TimelineEventCondition.MembershipChange -> it.v1.name
            TimelineEventCondition.ProfileChange -> "profile"
            TimelineEventCondition.AnyCustomStateEvent -> "custom"
            else -> "other"
        }
    }
}
