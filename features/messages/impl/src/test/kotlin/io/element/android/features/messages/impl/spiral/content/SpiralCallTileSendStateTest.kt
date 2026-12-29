/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.messages.impl.fixtures.aTimelineItemContentFactory
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A ring the send queue gave up on rings for nobody (1.0.5, Rust's `spiralCallOfContent`): only that one is a failed send. */
class SpiralCallTileSendStateTest {
    private val ring = CallNotifyContent(CallIntent.AUDIO, emptyList(), activeMembers = emptyList(), isJoined = false, callStartTsMillis = null)

    @Test
    fun `only a ring the send queue gave up on is a failed send, with its timestamp`() = runTest {
        val cases = listOf(
            null to false,
            LocalEventSendState.Sending.Event to false,
            LocalEventSendState.Failed.Unknown("error", isRecoverable = true) to false,
            LocalEventSendState.Failed.Unknown("error", isRecoverable = false) to true,
        )
        for ((state, sendFailed) in cases) {
            val item = anEventTimelineItem(content = ring, localSendState = state, timestamp = 1_234)
            val tile = aTimelineItemContentFactory().create(item) as SpiralCallTileContent
            assertWithMessage("$state").that(tile.sendFailed).isEqualTo(sendFailed)
            assertWithMessage("$state").that(tile.ringTsMillis).isEqualTo(1_234)
        }
    }
}
