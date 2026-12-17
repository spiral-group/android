/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications.spiral

import android.app.Notification
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.impl.intent.IntentProvider
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDataFactory
import io.element.android.libraries.push.impl.notifications.factories.NotificationCreator
import io.element.android.libraries.push.impl.notifications.factories.aNotificationAccountParams
import io.element.android.libraries.push.impl.notifications.factories.createNotificationCreator
import io.element.android.libraries.push.impl.notifications.fake.FakeActiveNotificationsProvider
import io.element.android.libraries.push.impl.notifications.fake.FakeNotificationCreator
import io.element.android.libraries.push.impl.notifications.fake.FakeRoomGroupMessageCreator
import io.element.android.libraries.push.impl.notifications.fake.FakeSummaryGroupMessageCreator
import io.element.android.libraries.push.impl.notifications.model.SimpleNotifiableEvent
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** «Your move» in the shade (A13 § 9.3): its channel, words and tap, one per post, no second alert for the same move. */
class SpiralActionNotificationsTest : RobolectricTest() {
    private val post = EventId("\$post")

    private fun aMove(eventId: EventId = AN_EVENT_ID, postEventId: EventId? = post, noisy: Boolean = true, isUpdated: Boolean = false) = SimpleNotifiableEvent(
        sessionId = A_SESSION_ID,
        roomId = A_ROOM_ID,
        eventId = eventId,
        editedEventId = null,
        noisy = noisy,
        title = "Alice",
        description = "Your move · placed O",
        type = SPIRAL_ACTION_EVENT_TYPE,
        timestamp = 0,
        soundName = null,
        canBeReplaced = true,
        isUpdated = isUpdated,
        subText = "Games night",
        postEventId = postEventId,
    )

    @Test
    fun `a move is drawn on Your move with the sender, the room and the post`() {
        var openedOn: EventId? = null
        val intentProvider = object : IntentProvider {
            override fun getViewRoomIntent(sessionId: SessionId, roomId: RoomId?, threadId: ThreadId?, eventId: EventId?, extras: Bundle?): Intent {
                openedOn = eventId
                return Intent(Intent.ACTION_VIEW)
            }
        }
        val notification = createNotificationCreator(intentProvider = intentProvider).createSimpleEventNotification(aNotificationAccountParams(), aMove())

        assertThat(notification.channelId).isEqualTo(SpiralChannels.YOUR_MOVE)
        assertThat(notification.extras.getString(NotificationCompat.EXTRA_TITLE)).isEqualTo("Alice")
        assertThat(notification.extras.getString(NotificationCompat.EXTRA_TEXT)).isEqualTo("Your move · placed O")
        assertThat(notification.extras.getString(NotificationCompat.EXTRA_SUB_TEXT)).isEqualTo("Games night")
        assertThat(notification.extras.getString(NotificationCreator.SPIRAL_ACTION_EVENT_ID_EXTRA)).isEqualTo(AN_EVENT_ID.value)
        // A new move alerts, also over an older one of the same post
        assertThat(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE).isEqualTo(0)
        assertThat(notification.flags and Notification.FLAG_AUTO_CANCEL).isNotEqualTo(0)
        // The tap opens the room on the post, never on the move itself, which is hidden
        assertThat(shadowOf(notification.contentIntent).savedIntent).isNotNull()
        assertThat(openedOn).isEqualTo(post)
    }

    @Test
    fun `the same move delivered again doesn't alert, and a move without a post opens the room`() {
        var openedOn: EventId? = AN_EVENT_ID
        val intentProvider = object : IntentProvider {
            override fun getViewRoomIntent(sessionId: SessionId, roomId: RoomId?, threadId: ThreadId?, eventId: EventId?, extras: Bundle?): Intent {
                openedOn = eventId
                return Intent(Intent.ACTION_VIEW)
            }
        }
        val notification = createNotificationCreator(intentProvider = intentProvider)
            .createSimpleEventNotification(aNotificationAccountParams(), aMove(postEventId = null, isUpdated = true))
        assertThat(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE).isNotEqualTo(0)
        assertThat(openedOn).isNull()
    }

    @Test
    fun `two moves of one post in one batch share one tag, the later drawn last, and both alert`() {
        val created = mutableListOf<SimpleNotifiableEvent>()
        val factory = DefaultNotificationDataFactory(
            notificationCreator = FakeNotificationCreator(
                createSimpleNotificationResult = lambdaRecorder { _, event ->
                    created += event
                    Notification()
                },
            ),
            roomGroupMessageCreator = FakeRoomGroupMessageCreator(),
            summaryGroupMessageCreator = FakeSummaryGroupMessageCreator(),
            activeNotificationsProvider = FakeActiveNotificationsProvider(),
        )
        val shown = factory.toNotifications(listOf(aMove(eventId = AN_EVENT_ID), aMove(eventId = AN_EVENT_ID_2)), aNotificationAccountParams())
        // Shown in this order on one tag, so the later replaces the earlier
        assertThat(shown.map { it.tag }.distinct()).containsExactly(NotificationCreator.spiralActionTag(A_ROOM_ID, post.value))
        assertThat(created.map { it.eventId }).containsExactly(AN_EVENT_ID, AN_EVENT_ID_2).inOrder()
        assertThat(created.map { it.isUpdated }).containsExactly(false, false)
    }

    @Test
    fun `moves are tagged by their post, and the move already shown is an update`() {
        val shown = Notification().apply { extras = Bundle().apply { putString(NotificationCreator.SPIRAL_ACTION_EVENT_ID_EXTRA, AN_EVENT_ID.value) } }
        val tag = NotificationCreator.spiralActionTag(A_ROOM_ID, post.value)
        val active: StatusBarNotification = mockk {
            every { id } returns NotificationIdProvider.getRoomEventNotificationId(A_SESSION_ID)
            every { this@mockk.tag } returns tag
            every { notification } returns shown
        }
        val created = mutableListOf<SimpleNotifiableEvent>()
        val factory = DefaultNotificationDataFactory(
            notificationCreator = FakeNotificationCreator(
                createSimpleNotificationResult = lambdaRecorder { _, event ->
                    created += event
                    Notification()
                },
            ),
            roomGroupMessageCreator = FakeRoomGroupMessageCreator(),
            summaryGroupMessageCreator = FakeSummaryGroupMessageCreator(),
            activeNotificationsProvider = FakeActiveNotificationsProvider(getNotificationsForSessionResult = { listOf(active) }),
        )

        val again = factory.toNotifications(listOf(aMove()), aNotificationAccountParams())
        val next = factory.toNotifications(listOf(aMove(eventId = AN_EVENT_ID_2)), aNotificationAccountParams())
        val noPost = factory.toNotifications(listOf(aMove(eventId = AN_EVENT_ID_2, postEventId = null)), aNotificationAccountParams())

        assertThat(again.single().tag).isEqualTo("${A_ROOM_ID.value}|spiral.action|${post.value}")
        assertThat(next.single().tag).isEqualTo(tag)
        assertThat(noPost.single().tag).isEqualTo("${A_ROOM_ID.value}|spiral.action|${AN_EVENT_ID_2.value}")
        assertThat(created.map { it.isUpdated }).containsExactly(true, false, false).inOrder()
        // Read as the room's own by the read-room clean-up
        assertThat(NotificationCreator.getMessageNotificationRoomId(tag)).isEqualTo(A_ROOM_ID)
    }
}
