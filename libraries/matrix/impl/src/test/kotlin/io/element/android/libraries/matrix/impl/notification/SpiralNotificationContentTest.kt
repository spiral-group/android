/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.notification

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustBatchNotificationResultOk
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustNotificationEventTimeline
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustNotificationItem
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiNotificationClient
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimelineEvent
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.NotificationStatus
import org.matrix.rustcomponents.sdk.TimelineEventContent

/**
 * A13 § 9.3: what a pushed event reads as before upstream's mapping, from the raw JSON the SDK gives. Whether an action pushes, and its
 * words, are the SDK fold's (W9 § 4.9), asked by the resolver.
 */
class SpiralNotificationContentTest {
    private val bob = SessionId("@bob:spiral.md")

    private fun action(content: String, sender: String = "@alice:spiral.md") =
        """{"type":"$SPIRAL_ACTION_EVENT_TYPE","sender":"$sender","content":$content}"""

    @Test
    fun `an action from an MXID goes to the resolver, whoever it mentions`() {
        for (content in listOf("""{"m.mentions":{"user_ids":["@bob:spiral.md"]}}""", """{"m.mentions":{"user_ids":["@carol:spiral.md"]}}""", "{}")) {
            val raw = action(content)
            assertThat(SpiralNotificationContent.of(raw)).isEqualTo(NotificationContent.MessageLike.SpiralAction(UserId("@alice:spiral.md"), raw))
        }
    }

    @Test
    fun `other events`() {
        fun of(type: String) = SpiralNotificationContent.of("""{"type":"$type","sender":"@alice:spiral.md","content":{}}""")
        assertThat(of("m.room.message")).isNull()
        assertThat(of("m.room.encrypted")).isNull()
        assertThat(of("org.matrix.msc4075.rtc.notification")).isNull()
        assertThat(of("org.matrix.msc3381.poll.start")).isNull()
        assertThat(of("com.spiral.app.state")).isEqualTo(NotificationContent.Dropped)
        // The «Not translated» marker, should the SDK ever hand one over (docs/DESIGNS/skipped-translation-marker.md)
        assertThat(of("com.spiral.tool.skipped")).isEqualTo(NotificationContent.Dropped)
        assertThat(of("org.example.custom")).isEqualTo(NotificationContent.Dropped)
        assertThat(SpiralNotificationContent.of("")).isNull()
        assertThat(SpiralNotificationContent.of("[]")).isNull()
        assertThat(SpiralNotificationContent.of(action("""{"m.mentions":{"user_ids":["@bob:spiral.md"]}}""", sender = "not an id")))
            .isEqualTo(NotificationContent.Dropped)
    }

    @Test
    fun `a move reaches the notification even though upstream can't map its type`() = runTest {
        // The SDK has no content for a custom type: upstream's mapping throws
        val custom = object : FakeFfiTimelineEvent() {
            override fun content(): TimelineEventContent = error("This event content is not supported")
        }
        val raw = action("""{"m.mentions":{"user_ids":["@bob:spiral.md"]},"summary":{"line":"placed O"}}""")
        val service = RustNotificationService(
            sessionId = bob,
            notificationClient = FakeFfiNotificationClient(
                notificationItemResult = mapOf(
                    AN_EVENT_ID.value to aRustBatchNotificationResultOk(
                        NotificationStatus.Event(aRustNotificationItem(aRustNotificationEventTimeline(custom), rawEvent = raw))
                    ),
                ),
            ),
            dispatchers = testCoroutineDispatchers(),
            clock = FakeSystemClock(),
            roomName = { _, info -> info.displayName },
        )
        val content = service.getNotifications(mapOf(A_ROOM_ID to listOf(AN_EVENT_ID))).getOrThrow()[AN_EVENT_ID]!!.getOrThrow().content
        assertThat((content as NotificationContent.MessageLike.SpiralAction).rawEvent).isEqualTo(raw)
    }
}
