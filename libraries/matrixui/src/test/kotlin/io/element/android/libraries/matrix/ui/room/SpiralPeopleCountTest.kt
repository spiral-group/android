/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.tests.testutils.test
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class SpiralPeopleCountTest {
    @Test
    fun `a failed read is tried again after 5 s, twice as long each time, at most a minute`() {
        assertThat((0..6).map { membersReadRetryDelay(it) })
            .containsExactly(5.seconds, 10.seconds, 20.seconds, 40.seconds, 60.seconds, 60.seconds, 60.seconds)
            .inOrder()
    }

    @Test
    fun `a first read that failed with none cached is read again while shown, and never after`() = runTest {
        var reads = 0
        val room = FakeBaseRoom(updateMembersResult = { reads++ })
        val failed = RoomMembersState.Error(IllegalStateException("offline"), prevRoomMembers = null)
        Presenter { room.RetryFailedMembersRead(failed) }.test {
            advanceTimeBy(4_999)
            runCurrent()
            assertThat(reads).isEqualTo(0)
            advanceTimeBy(2)
            runCurrent()
            assertThat(reads).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
        // Gone from the screen: no read waits behind it
        Presenter { room.RetryFailedMembersRead(failed.copy(failure = IllegalStateException("again"))) }.test {
            advanceTimeBy(1_000)
            runCurrent()
            cancelAndIgnoreRemainingEvents()
        }
        advanceTimeBy(120_000)
        runCurrent()
        assertThat(reads).isEqualTo(1)
    }

    @Test
    fun `a failed read that kept members is not read again here`() = runTest {
        var reads = 0
        val room = FakeBaseRoom(updateMembersResult = { reads++ })
        val cached = RoomMembersState.Error(IllegalStateException("offline"), prevRoomMembers = persistentListOf(aRoomMember()))
        Presenter { room.RetryFailedMembersRead(cached) }.test {
            advanceTimeBy(60_000)
            runCurrent()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(reads).isEqualTo(0)
    }
}
