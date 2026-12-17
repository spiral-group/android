/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl.notifications

import android.app.Notification
import androidx.core.graphics.drawable.IconCompat
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver
import io.element.android.features.call.impl.spiral.RingSlot
import io.element.android.features.call.impl.spiral.ringDeadline
import io.element.android.features.call.impl.spiral.ringId
import io.element.android.features.call.impl.ui.IncomingCallActivity
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrixmedia.test.FakeImageLoaderHolder
import io.element.android.libraries.push.test.notifications.push.FakeNotificationBitmapLoader
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class RingingCallNotificationCreatorTest : RobolectricTest() {
    @Test
    fun `createNotification - with no associated MatrixClient does nothing`() = runTest {
        val notificationCreator = createRingingCallNotificationCreator(
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.failure(IllegalStateException("No client found")) })
        )

        val result = notificationCreator.createTestNotification()

        assertThat(result).isNull()
    }

    @Test
    fun `createNotification - creates a valid notification`() = runTest {
        val notificationCreator = createRingingCallNotificationCreator(
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(FakeMatrixClient()) })
        )

        val result = notificationCreator.createTestNotification()

        assertThat(result).isNotNull()
    }

    @Test
    fun `createNotification - tries to load the avatar URL`() = runTest {
        val getUserIconLambda = lambdaRecorder<AvatarData, ImageLoader, IconCompat?> { _, _ -> null }
        val notificationCreator = createRingingCallNotificationCreator(
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(FakeMatrixClient()) }),
            notificationBitmapLoader = FakeNotificationBitmapLoader(getUserIconResult = getUserIconLambda)
        )

        notificationCreator.createTestNotification()

        getUserIconLambda.assertions().isCalledOnce()
    }

    @Test
    fun `createNotification - use the correct style for video call`() = runTest {
        val notificationCreator = createRingingCallNotificationCreator(
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(FakeMatrixClient()) }),
        )

        val notification = notificationCreator.createTestNotification()
        assertThat(notification?.category).isEqualTo("call")

        val acceptAction = notification?.actions?.get(1)
        assertThat(acceptAction?.title?.toString()).isEqualTo("Video")
    }

    @Test
    fun `createNotification - use the correct style for audio call`() = runTest {
        val notificationCreator = createRingingCallNotificationCreator(
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(FakeMatrixClient()) }),
        )

        val notification = notificationCreator.createTestNotification(audioOnly = true)
        assertThat(notification?.category).isEqualTo("call")

        val acceptAction = notification?.actions?.get(1)
        assertThat(acceptAction?.title?.toString()).isEqualTo("Answer")
    }

    @Test
    fun `createNotification - the answer action goes through IncomingCallActivity, asking it to answer straight away`() = runTest {
        val notificationCreator = createRingingCallNotificationCreator(
            matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(FakeMatrixClient()) }),
        )

        val notification = notificationCreator.createTestNotification()

        // Not ElementCallActivity: naming the WebView activity here made the Answer button open the
        // WebView call whatever FeatureFlags.NativeCall was set to.
        val answerIntent = shadowOf(notification?.actions?.get(1)?.actionIntent).savedIntent
        assertThat(answerIntent.component?.className).isEqualTo(IncomingCallActivity::class.java.name)
        assertThat(answerIntent.getBooleanExtra(IncomingCallActivity.EXTRA_ANSWER_IMMEDIATELY, false)).isTrue()
        assertThat(answerIntent.hasExtra(IncomingCallActivity.EXTRA_NOTIFICATION_DATA)).isTrue()
    }

    // AGENT-PLATFORM: Spiral's ring (K1-K3 § 6.3 row 8): a tap on the body shows the ring's screen, it doesn't answer
    @Test
    fun `createNotification - tapping the notification body shows the ring's screen, without answering`() = runTest {
        val notification = creator().createTestNotification()

        val contentIntent = shadowOf(notification?.contentIntent).savedIntent
        assertThat(contentIntent.component?.className).isEqualTo(IncomingCallActivity::class.java.name)
        assertThat(contentIntent.getBooleanExtra(IncomingCallActivity.EXTRA_ANSWER_IMMEDIATELY, false)).isFalse()
        assertThat(shadowOf(notification?.fullScreenIntent).savedIntent.filterEquals(contentIntent)).isTrue()
    }

    // AGENT-PLATFORM: every intent of a ring is its own (§ 6.3): request codes are shared, extras aren't compared
    @Test
    fun `createNotification - every intent names its ring, with the ring's deadline`() = runTest {
        val notification = creator().createTestNotification()!!
        val intents = listOf(notification.contentIntent, notification.deleteIntent, notification.actions[0].actionIntent, notification.actions[1].actionIntent)
            .map { shadowOf(it).savedIntent }
        intents.forEach {
            assertThat(it.data.toString()).isEqualTo("spiral-ring:ring-7")
            assertThat(it.ringId()).isEqualTo("ring-7")
            assertThat(it.ringDeadline()).isEqualTo(123_456L)
        }
    }

    // AGENT-PLATFORM: a swipe isn't upstream's decline: before the deadline it is, after it it is the timeout (§ 6.3 row 9)
    @Test
    fun `createNotification - the swipe is its own intent, the decline its own`() = runTest {
        val notification = creator().createTestNotification()!!
        assertThat(shadowOf(notification.deleteIntent).savedIntent.action).isEqualTo(DeclineCallBroadcastReceiver.ACTION_DISMISS)
        assertThat(shadowOf(notification.actions[0].actionIntent).savedIntent.action).isEqualTo(DeclineCallBroadcastReceiver.ACTION_DECLINE)
    }

    // AGENT-PLATFORM: the ring's own time plus 5 s, and only a ring with no call live rings on (§ 6.3 row 1, § 6.4)
    @Test
    fun `createNotification - times out 5 s after the ring's end, insistent, on the ringing channel`() = runTest {
        val notification = creator().createTestNotification()!!
        assertThat(notification.timeoutAfter).isEqualTo(35_000L)
        assertThat(notification.flags and Notification.FLAG_INSISTENT).isNotEqualTo(0)
        assertThat(notification.channelId).isEqualTo("channelId")
        assertThat(notification.fullScreenIntent).isNotNull()
    }

    @Test
    fun `createNotification - a ring during a call is quiet, on the waiting channel, still with its full-screen intent`() = runTest {
        val notification = creator().createTestNotification(waiting = true)!!
        assertThat(notification.channelId).isEqualTo(SpiralChannels.CALL_WAITING)
        assertThat(notification.flags and Notification.FLAG_INSISTENT).isEqualTo(0)
        // Without one, Android refuses a CallStyle notification that isn't a foreground service's (W7 § 8.4)
        assertThat(notification.fullScreenIntent).isNotNull()
    }

    // AGENT-PLATFORM: a tap on the body leaves the ring ringing: Back from its screen still has the notification (review of K3b)
    @Test
    fun `createNotification - a tap on the body doesn't take the ring away`() = runTest {
        val notification = creator().createTestNotification()!!
        assertThat(notification.flags and Notification.FLAG_AUTO_CANCEL).isEqualTo(0)
    }

    // AGENT-PLATFORM: the person in a direct chat, «Room — Person» in a group (W7 § 8.3)
    @Test
    fun `createNotification - the caller in a direct chat, the room and the caller in a group`() = runTest {
        val dm = creator().createTestNotification(isDm = true)!!
        val group = creator().createTestNotification(isDm = false)!!
        assertThat(callerOf(dm)).isEqualTo("Johnnie Murphy")
        assertThat(callerOf(group)).isEqualTo("Room — Johnnie Murphy")
    }

    @Suppress("DEPRECATION")
    private fun callerOf(notification: Notification): String? = (notification.extras.get(
        Notification.EXTRA_CALL_PERSON
    ) as? android.app.Person)?.name?.toString()

    private fun creator() = createRingingCallNotificationCreator(
        matrixClientProvider = FakeMatrixClientProvider(getClient = { Result.success(FakeMatrixClient()) })
    )

    private suspend fun RingingCallNotificationCreator.createTestNotification(
        audioOnly: Boolean = false,
        waiting: Boolean = false,
        isDm: Boolean = false,
    ) = createNotification(
        sessionId = A_SESSION_ID,
        roomId = A_ROOM_ID,
        eventId = AN_EVENT_ID,
        senderId = A_USER_ID_2,
        roomName = "Room",
        senderDisplayName = "Johnnie Murphy",
        roomAvatarUrl = "https://example.com/avatar.jpg",
        notificationChannelId = "channelId",
        timestamp = 0L,
        expirationTimestamp = 20L,
        textContent = "textContent",
        audioOnly = audioOnly,
        slot = RingSlot(ringId = "ring-7", waiting = waiting, remainingMs = 30_000, deadlineElapsedMs = 123_456, isDm = isDm), // AGENT-PLATFORM
    )

    private fun createRingingCallNotificationCreator(
        matrixClientProvider: FakeMatrixClientProvider = FakeMatrixClientProvider(),
        imageLoaderHolder: FakeImageLoaderHolder = FakeImageLoaderHolder(),
        notificationBitmapLoader: FakeNotificationBitmapLoader = FakeNotificationBitmapLoader(),
    ) = RingingCallNotificationCreator(
        context = InstrumentationRegistry.getInstrumentation().targetContext,
        matrixClientProvider = matrixClientProvider,
        imageLoaderHolder = imageLoaderHolder,
        notificationBitmapLoader = notificationBitmapLoader,
    )
}
