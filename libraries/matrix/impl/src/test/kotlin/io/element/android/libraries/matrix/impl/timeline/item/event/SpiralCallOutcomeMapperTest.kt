/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.SpiralCallOutcome
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import org.junit.Test
import org.matrix.rustcomponents.sdk.RtcCallOutcome
import org.matrix.rustcomponents.sdk.TimelineItemContent

class SpiralCallOutcomeMapperTest {
    @Test
    fun `a call keeps how it rang and what came of it`() {
        val result = TimelineEventContentMapper().map(
            TimelineItemContent.RtcNotification(
                callIntent = "audio",
                declinedBy = emptyList(),
                activeMembers = listOf(A_USER_ID.value),
                callStartTsMillis = 1u,
                isJoined = true,
                notificationType = "ring",
                lifetimeMs = 30_000u,
                outcome = RtcCallOutcome(
                    answeredBy = listOf(A_USER_ID_2.value),
                    answeredTsMillis = 2u,
                    joinedBy = listOf(A_USER_ID.value, A_USER_ID_2.value),
                    firstJoinedTsMillis = 3u,
                    ownUserJoined = true,
                    endedTsMillis = 4u,
                    agentsAnswer = true,
                ),
            )
        )
        assertThat(result).isEqualTo(
            CallNotifyContent(
                callIntent = CallIntent.AUDIO,
                declinedBy = emptyList(),
                activeMembers = listOf(A_USER_ID),
                isJoined = true,
                callStartTsMillis = 1L,
                notificationType = "ring",
                lifetimeMillis = 30_000L,
                outcome = SpiralCallOutcome(
                    answeredBy = listOf(A_USER_ID_2),
                    answeredTimestamp = 2L,
                    joinedBy = listOf(A_USER_ID, A_USER_ID_2),
                    firstJoinedTimestamp = 3L,
                    ownUserJoined = true,
                    endedTimestamp = 4L,
                    agentsAnswer = true,
                ),
            )
        )
    }

    @Test
    fun `a call that nobody joined has no times`() {
        val result = TimelineEventContentMapper().map(
            TimelineItemContent.RtcNotification(
                callIntent = null,
                declinedBy = emptyList(),
                activeMembers = emptyList(),
                callStartTsMillis = null,
                isJoined = false,
                notificationType = null,
                lifetimeMs = null,
                outcome = RtcCallOutcome(emptyList(), null, emptyList(), null, false, null, false),
            )
        ) as CallNotifyContent
        assertThat(result.notificationType).isNull()
        assertThat(result.lifetimeMillis).isNull()
        assertThat(result.outcome).isEqualTo(SpiralCallOutcome(emptyList(), null, emptyList(), null, false, null, false))
    }
}
