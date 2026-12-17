/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The room's refused moves and «Review» on its line (SDK spiral.28). */
class DefaultSpiralPostMovesPausedTest {
    private val bob = UserId("@bob:server.org")
    private val carol = UserId("@carol:server.org")

    private val trusted = mutableListOf<Map<UserId, List<DeviceId>>>()
    private val withdrawn = mutableListOf<List<UserId>>()

    // No sendRaw: «Review» sends nothing, a send would fail the test
    private fun TestScope.room() = FakeBaseRoom(
        roomCoroutineScope = backgroundScope,
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(
                ignoreDeviceTrustResult = {
                    trusted += it
                    Result.success(Unit)
                },
                withdrawVerificationResult = {
                    withdrawn += it
                    Result.success(Unit)
                },
            ),
        ),
    )

    /** A sheet that agrees to everyone, and what it was asked about. */
    private class Agreeing : SpiralSendRefusalSheet {
        val asked = mutableListOf<SpiralRawSendException>()
        var finished = 0

        override suspend fun ask(refusal: SpiralRawSendException, room: io.element.android.libraries.matrix.api.room.BaseRoom): SpiralRefusalAnswer {
            asked += refusal
            return SpiralRefusalAnswer.SendAnyway
        }

        override fun finished() {
            finished++
        }
    }

    @Test
    fun `review opens the resolve sheet for that refusal's users, one at a time, and send anyway sets their devices aside`() = runTest {
        val movesPaused = DefaultSpiralPostMovesPaused(room())
        val sheet = Agreeing()
        val devices = mapOf(bob to listOf(DeviceId("BOBPAD")), carol to listOf(DeviceId("CAROLPAD")))

        movesPaused.review(SpiralRawSendException.InsecureDevices(devices), sheet)

        assertThat(sheet.asked.map { (it as SpiralRawSendException.InsecureDevices).devices.keys }).containsExactly(setOf(bob), setOf(carol)).inOrder()
        assertThat(trusted.flatMap { it.keys }).containsExactly(bob, carol)
        assertThat(sheet.finished).isEqualTo(1)
    }

    @Test
    fun `review of a changed identity withdraws that user's verification`() = runTest {
        val movesPaused = DefaultSpiralPostMovesPaused(room())

        movesPaused.review(SpiralRawSendException.IdentityViolations(listOf(bob)), Agreeing())

        assertThat(withdrawn).containsExactly(listOf(bob))
        assertThat(trusted).isEmpty()
    }

    @Test
    fun `not now on the sheet sets nobody aside`() = runTest {
        val movesPaused = DefaultSpiralPostMovesPaused(room())

        val refusal = SpiralRawSendException.InsecureDevices(mapOf(bob to listOf(DeviceId("BOBPAD"))))
        val reviewed = movesPaused.review(refusal, { _, _ -> SpiralRefusalAnswer.NotNow })

        assertThat(trusted).isEmpty()
        // The person's own answer: nothing to tell them
        assertThat(reviewed.isSuccess).isTrue()
    }

    @Test
    fun `a sheet that couldn't be shown is a failed review, nobody set aside, for the line to say so`() = runTest {
        val movesPaused = DefaultSpiralPostMovesPaused(room())

        val refusal = SpiralRawSendException.InsecureDevices(mapOf(bob to listOf(DeviceId("BOBPAD"))))
        val reviewed = movesPaused.review(refusal, { _, _ -> SpiralRefusalAnswer.NotShown })

        assertThat(reviewed.isFailure).isTrue()
        assertThat(trusted).isEmpty()
    }

    @Test
    fun `a refusal naming nobody is a failed review, asking nobody`() = runTest {
        val movesPaused = DefaultSpiralPostMovesPaused(room())
        val sheet = Agreeing()

        val reviewed = movesPaused.review(SpiralRawSendException.IdentityViolations(emptyList()), sheet)

        assertThat(reviewed.isFailure).isTrue()
        assertThat(sheet.asked).isEmpty()
    }

    @Test
    fun `a user who couldn't be set aside is a failed review`() = runTest {
        val broken = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(events = FakeSpiralRoomEvents(withdrawVerificationResult = { Result.failure(IllegalStateException("down")) })),
        )

        val reviewed = DefaultSpiralPostMovesPaused(broken).review(SpiralRawSendException.IdentityViolations(listOf(bob)), Agreeing())

        assertThat(reviewed.isFailure).isTrue()
    }

    @Test
    fun `every refusal is told as it comes, the newest kept for a slow listener, none replayed to a new one`() = runTest {
        val movesPaused = DefaultSpiralPostMovesPaused(room())
        val first = SpiralRawSendException.IdentityViolations(listOf(bob))
        val second = SpiralRawSendException.IdentityViolations(listOf(carol))
        val heard = mutableListOf<SpiralRawSendException>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { movesPaused.refusals.collect { heard += it } }

        movesPaused.refused(first)
        movesPaused.refused(second)
        val late = mutableListOf<SpiralRawSendException>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { movesPaused.refusals.collect { late += it } }

        assertThat(heard).containsExactly(first, second).inOrder()
        assertThat(late).isEmpty()
    }
}
