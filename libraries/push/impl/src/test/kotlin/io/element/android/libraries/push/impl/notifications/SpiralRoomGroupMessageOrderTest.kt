/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import android.app.Notification
import androidx.core.app.NotificationCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.A_TIMESTAMP
import io.element.android.libraries.matrixmedia.test.FakeImageLoader
import io.element.android.libraries.push.impl.notifications.factories.QUICK_REPLY_ACTION_TITLE
import io.element.android.libraries.push.impl.notifications.factories.aNotificationAccountParams
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * FCM's re-delivery after a force-stop can hand a room's messages over out of order (RELEASE-1.0.5, staging day D5):
 * the room's notification must still name the newest as the latest and show its lines in time order.
 */
class SpiralRoomGroupMessageOrderTest : RobolectricTest() {
    @Test
    fun `messages arriving out of order make the newest the latest`() = runTest {
        val result = createRoomMessage(
            listOf(
                anEvent("\$newest", "newest", A_TIMESTAMP + 20),
                anEvent("\$oldest", "oldest", A_TIMESTAMP),
                anEvent("\$middle", "middle", A_TIMESTAMP + 10),
            )
        )
        assertThat(result.`when`).isEqualTo(A_TIMESTAMP + 20)
        assertThat(result.tickerText.toString()).endsWith("newest")
    }

    @Test
    fun `messages arriving out of order are shown in time order`() = runTest {
        val result = createRoomMessage(
            listOf(
                anEvent("\$newest", "newest", A_TIMESTAMP + 20),
                anEvent("\$oldest", "oldest", A_TIMESTAMP),
                anEvent("\$middle", "middle", A_TIMESTAMP + 10),
            )
        )
        assertThat(result.lines()).containsExactly("oldest", "middle", "newest").inOrder()
    }

    @Test
    fun `messages with the same timestamp keep their arrival order`() = runTest {
        val result = createRoomMessage(
            listOf(
                anEvent("\$first", "first", A_TIMESTAMP),
                anEvent("\$second", "second", A_TIMESTAMP),
                anEvent("\$third", "third", A_TIMESTAMP),
            )
        )
        assertThat(result.lines()).containsExactly("first", "second", "third").inOrder()
        assertThat(result.tickerText.toString()).endsWith("third")
    }

    @Test
    fun `whether a reply is offered follows the newest message, not the last to arrive`() = runTest {
        val result = createRoomMessage(
            listOf(
                anEvent("\$newest", "newest", A_TIMESTAMP + 10, canSendMessage = false),
                anEvent("\$older", "older", A_TIMESTAMP, canSendMessage = true),
            )
        )
        assertThat(result.actionTitles()).doesNotContain(QUICK_REPLY_ACTION_TITLE)
    }

    @Test
    fun `a reply is offered when the newest message allows it, though an older one arrives last`() = runTest {
        val result = createRoomMessage(
            listOf(
                anEvent("\$newest", "newest", A_TIMESTAMP + 10, canSendMessage = true),
                anEvent("\$older", "older", A_TIMESTAMP, canSendMessage = false),
            )
        )
        assertThat(result.actionTitles()).contains(QUICK_REPLY_ACTION_TITLE)
    }

    @Test
    fun `an older message in a later batch goes among the shown lines in time order`() = runTest {
        val shown = createRoomMessage(
            listOf(
                anEvent("\$middle", "middle", A_TIMESTAMP + 10),
                anEvent("\$newest", "newest", A_TIMESTAMP + 20),
            )
        )
        val result = createRoomMessage(listOf(anEvent("\$oldest", "oldest", A_TIMESTAMP)), existingNotification = shown)
        assertThat(result.lines()).isEqualTo(listOf("oldest", "middle", "newest"))
        assertThat(result.`when`).isEqualTo(A_TIMESTAMP + 20)
        assertThat(result.tickerText.toString()).endsWith("newest")
    }

    @Test
    fun `an image keeps its caption after it when a later batch brings an older message`() = runTest {
        val image = anEvent("\$image", "caption", A_TIMESTAMP + 10).copy(imageUriString = "content://image", imageMimeType = "image/jpeg")
        val shown = createRoomMessage(listOf(image))
        val result = createRoomMessage(listOf(anEvent("\$older", "older", A_TIMESTAMP)), existingNotification = shown)
        // The image's own line is common_image, which createNotificationCreator's fake string provider renders as "test"
        assertThat(result.lines()).isEqualTo(listOf("older", "test", "caption"))
        assertThat(result.messages().map { it.dataMimeType }).isEqualTo(listOf(null, "image/jpeg", null))
    }

    @Test
    fun `in a thread, the reply answers the newest message shown, not the older one that arrived last`() = runTest {
        val shown = createRoomMessage(
            listOf(
                anEvent("\$middle", "middle", A_TIMESTAMP + 10, threadId = A_THREAD_ID),
                anEvent("\$newest", "newest", A_TIMESTAMP + 20, threadId = A_THREAD_ID),
            ),
            threadId = A_THREAD_ID,
        )
        val result = createRoomMessage(
            listOf(anEvent("\$oldest", "oldest", A_TIMESTAMP, threadId = A_THREAD_ID)),
            threadId = A_THREAD_ID,
            existingNotification = shown,
        )
        assertThat(result.replyTarget()).isEqualTo("\$newest")
    }

    @Test
    fun `in a thread, the reply never answers a reply of our own`() = runTest {
        val shown = createRoomMessage(
            listOf(anEvent("\$theirs", "theirs", A_TIMESTAMP, threadId = A_THREAD_ID)),
            threadId = A_THREAD_ID,
        )
        val result = createRoomMessage(
            listOf(anEvent("\$ours", "ours", A_TIMESTAMP + 10, threadId = A_THREAD_ID).copy(outGoingMessage = true)),
            threadId = A_THREAD_ID,
            existingNotification = shown,
        )
        assertThat(result.replyTarget()).isEqualTo("\$theirs")
    }

    @Test
    fun `a reply of our own and its failure stay last when the phone's clock is behind`() = runTest {
        val shown = createRoomMessage(listOf(anEvent("\$theirs", "theirs", A_TIMESTAMP + 20)))
        val ours = anEvent("\$ours", "ours", A_TIMESTAMP).copy(outGoingMessage = true)
        val withReply = createRoomMessage(listOf(ours), existingNotification = shown)
        assertThat(withReply.lines()).isEqualTo(listOf("theirs", "ours"))
        val result = createRoomMessage(listOf(ours.copy(outGoingMessageFailed = true)), existingNotification = withReply)
        // The failure's line is notification_inline_reply_failed, which createNotificationCreator's fake string provider renders as "test"
        assertThat(result.lines()).isEqualTo(listOf("theirs", "ours", "test"))
    }

    private suspend fun createRoomMessage(
        events: List<NotifiableMessageEvent>,
        threadId: ThreadId? = null,
        existingNotification: Notification? = null,
    ): Notification =
        createRoomGroupMessageCreator().createRoomMessage(
            notificationAccountParams = aNotificationAccountParams(),
            events = events,
            roomId = A_ROOM_ID,
            threadId = threadId,
            imageLoader = FakeImageLoader(),
            existingNotification = existingNotification,
        )

    private fun Notification.actionTitles() = actions?.map { it.title }.orEmpty()

    private fun Notification.replyTarget(): String? {
        val reply = actions.orEmpty().single { it.title == QUICK_REPLY_ACTION_TITLE }
        return shadowOf(reply.actionIntent).savedIntent.getStringExtra(NotificationBroadcastReceiver.KEY_EVENT_ID)
    }

    private fun anEvent(eventId: String, body: String, timestamp: Long, canSendMessage: Boolean = true, threadId: ThreadId? = null) =
        aNotifiableMessageEvent(eventId = EventId(eventId), body = body, timestamp = timestamp, canSendMessage = canSendMessage, threadId = threadId)

    private fun Notification.messages() = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this)!!.messages

    private fun Notification.lines(): List<String> = messages().map { it.text.toString() }
}
