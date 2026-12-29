/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustEventTimelineItem
import io.element.android.libraries.matrix.test.A_UNIQUE_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import org.junit.Test
import org.matrix.rustcomponents.sdk.EventSendState
import org.matrix.rustcomponents.sdk.QueueWedgeError
import org.matrix.rustcomponents.sdk.Reaction
import org.matrix.rustcomponents.sdk.ReactionSenderData

/** W3 § 6.2.1: a failed reaction of mine holds up the send queue, so its state comes through. */
class SpiralReactionSendStateMapperTest {
    @Test
    fun `a reaction keeps where it stands in the send queue`() {
        val failed = EventSendState.SendingFailed(QueueWedgeError.GenericApiError("refused"), isRecoverable = false)
        val mapped = EventTimelineItemMapper().map(
            aRustEventTimelineItem(
                reactions = listOf(
                    Reaction("👍", listOf(ReactionSenderData(A_USER_ID.value, 1u, failed))),
                    Reaction("❤️", listOf(ReactionSenderData(A_USER_ID.value, 2u, null))),
                ),
            ),
            A_UNIQUE_ID,
        )
        assertThat(mapped.reactions.map { it.senders.single().sendState }).containsExactly(
            LocalEventSendState.Failed.Unknown("refused", isRecoverable = false),
            null,
        ).inOrder()
    }
}
