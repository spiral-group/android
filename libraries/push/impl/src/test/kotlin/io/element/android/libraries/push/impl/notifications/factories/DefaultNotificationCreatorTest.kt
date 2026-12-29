/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications.factories

import android.app.Notification
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.NotificationConfig
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_COLOR_INT
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.matrixmedia.test.FakeImageLoader
import io.element.android.libraries.matrixmedia.test.FakeInitialsAvatarBitmapGenerator
import io.element.android.libraries.push.api.notifications.NotificationBitmapLoader
import io.element.android.libraries.push.impl.intent.IntentProvider
import io.element.android.libraries.push.impl.notifications.DefaultNotificationBitmapLoader
import io.element.android.libraries.push.impl.notifications.NotificationActionIds
import io.element.android.libraries.push.impl.notifications.RoomEventGroupInfo
import io.element.android.libraries.push.impl.notifications.channels.DefaultNotificationChannels
import io.element.android.libraries.push.impl.notifications.channels.FakeNotificationChannels
import io.element.android.libraries.push.impl.notifications.channels.NotificationChannels
import io.element.android.libraries.push.impl.notifications.factories.action.AcceptInvitationActionFactory
import io.element.android.libraries.push.impl.notifications.factories.action.MarkAsReadActionFactory
import io.element.android.libraries.push.impl.notifications.factories.action.QuickReplyActionFactory
import io.element.android.libraries.push.impl.notifications.factories.action.RejectInvitationActionFactory
import io.element.android.libraries.push.impl.notifications.fixtures.aFallbackNotifiableEvent
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.InviteNotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.SimpleNotifiableEvent
import io.element.android.libraries.push.impl.notifications.shortcut.createShortcutId
import io.element.android.libraries.push.impl.notifications.spiral.spiralNotificationAccountLabel
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.services.toolbox.test.sdk.FakeBuildVersionSdkIntProvider
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import io.element.android.services.toolbox.test.systemclock.A_FAKE_TIMESTAMP
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment

class DefaultNotificationCreatorTest : RobolectricTest() {
    @Test
    fun `test createDiagnosticNotification`() {
        val sut = createNotificationCreator()
        val result = sut.createDiagnosticNotification(
            color = A_COLOR_INT,
        )
        result.commonAssertions(
            expectedGroup = null,
            expectedCategory = NotificationCompat.CATEGORY_STATUS,
        )
    }

    @Test
    fun `test createUnregistrationNotification`() {
        val sut = createNotificationCreator()
        val matrixUser = aMatrixUser()
        val result = sut.createUnregistrationNotification(
            notificationAccountParams = aNotificationAccountParams(
                user = matrixUser,
            ),
        )
        result.commonAssertions(
            expectedGroup = matrixUser.userId.value,
            expectedCategory = NotificationCompat.CATEGORY_ERROR,
        )
    }

    @Test
    fun `test createFallbackNotification`() {
        val channelIdForMessage = lambdaRecorder<SessionId, Boolean, String> { _, _ -> A_CHANNEL_ID }
        val sut = createNotificationCreator(
            notificationChannels = FakeNotificationChannels(channelIdForMessage = channelIdForMessage),
        )
        val result = sut.createFallbackNotification(
            existingNotification = null,
            notificationAccountParams = aNotificationAccountParams(),
            fallbackNotifiableEvents = listOf(
                aFallbackNotifiableEvent(),
            )
        )
        result.commonAssertions(
            expectedCategory = null,
        )
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        // The notification must be posted on the silent channel.
        channelIdForMessage.assertions().isCalledOnce().with(value(A_SESSION_ID), value(false))
    }

    @Test
    fun `test createFallbackNotification noisy`() {
        val channelIdForMessage = lambdaRecorder<SessionId, Boolean, String> { _, _ -> A_CHANNEL_ID }
        val sut = createNotificationCreator(
            notificationChannels = FakeNotificationChannels(channelIdForMessage = channelIdForMessage),
        )
        val result = sut.createFallbackNotification(
            existingNotification = null,
            notificationAccountParams = aNotificationAccountParams(),
            fallbackNotifiableEvents = listOf(
                aFallbackNotifiableEvent(noisy = true),
            )
        )
        result.commonAssertions(
            expectedCategory = null,
        )
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        // The notification must be posted on the noisy channel.
        channelIdForMessage.assertions().isCalledOnce().with(value(A_SESSION_ID), value(true))
    }

    @Test
    fun `test createFallbackNotification is noisy when at least one event is noisy`() {
        val channelIdForMessage = lambdaRecorder<SessionId, Boolean, String> { _, _ -> A_CHANNEL_ID }
        val sut = createNotificationCreator(
            notificationChannels = FakeNotificationChannels(channelIdForMessage = channelIdForMessage),
        )
        val result = sut.createFallbackNotification(
            existingNotification = null,
            notificationAccountParams = aNotificationAccountParams(),
            fallbackNotifiableEvents = listOf(
                aFallbackNotifiableEvent(noisy = false),
                aFallbackNotifiableEvent(eventId = AN_EVENT_ID_2, noisy = true),
            )
        )
        result.commonAssertions(
            expectedCategory = null,
        )
        channelIdForMessage.assertions().isCalledOnce().with(value(A_SESSION_ID), value(true))
    }

    @Test
    fun `test createSimpleEventNotification`() {
        val sut = createNotificationCreator()
        val result = sut.createSimpleEventNotification(
            notificationAccountParams = aNotificationAccountParams(),
            SimpleNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                noisy = false,
                title = "title",
                description = "description",
                type = null,
                timestamp = A_FAKE_TIMESTAMP,
                soundName = null,
                canBeReplaced = false,
                isRedacted = false,
                isUpdated = false,
            ),
        )
        result.commonAssertions(
            expectedCategory = null,
        )
    }

    @Test
    fun `test createSimpleEventNotification noisy`() {
        val sut = createNotificationCreator(
            enterpriseService = FakeEnterpriseService(
                getNoisyNotificationChannelIdResult = { null },
            ),
        )
        val result = sut.createSimpleEventNotification(
            notificationAccountParams = aNotificationAccountParams(),
            SimpleNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                noisy = true,
                title = "title",
                description = "description",
                type = null,
                timestamp = A_FAKE_TIMESTAMP,
                soundName = null,
                canBeReplaced = false,
                isRedacted = false,
                isUpdated = false,
            ),
        )
        result.commonAssertions(
            expectedCategory = null,
        )
    }

    @Test
    fun `test createRoomInvitationNotification`() {
        val sut = createNotificationCreator()
        val result = sut.createRoomInvitationNotification(
            notificationAccountParams = aNotificationAccountParams(),
            InviteNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                noisy = false,
                title = "title",
                description = "description",
                type = null,
                timestamp = A_FAKE_TIMESTAMP,
                soundName = null,
                canBeReplaced = false,
                isRedacted = false,
                isUpdated = false,
                roomName = "roomName",
            ),
        )
        result.commonAssertions(
            expectedCategory = null,
        )
        val actionTitles = result.actions?.map { it.title }.orEmpty() // AGENT-PLATFORM: a notification without actions has none
        assertThat(actionTitles).isEqualTo(
            listOfNotNull(
                REJECT_INVITATION_ACTION_TITLE.takeIf { NotificationConfig.SHOW_ACCEPT_AND_DECLINE_INVITE_ACTIONS },
                ACCEPT_INVITATION_ACTION_TITLE.takeIf { NotificationConfig.SHOW_ACCEPT_AND_DECLINE_INVITE_ACTIONS },
            )
        )
    }

    @Test
    fun `test createRoomInvitationNotification noisy`() {
        val sut = createNotificationCreator(
            enterpriseService = FakeEnterpriseService(
                getNoisyNotificationChannelIdResult = { null },
            ),
        )
        val result = sut.createRoomInvitationNotification(
            notificationAccountParams = aNotificationAccountParams(),
            InviteNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                noisy = true,
                title = "title",
                description = "description",
                type = null,
                timestamp = A_FAKE_TIMESTAMP,
                soundName = null,
                canBeReplaced = false,
                isRedacted = false,
                isUpdated = false,
                roomName = "roomName",
            ),
        )
        result.commonAssertions(
            expectedCategory = null,
        )
    }

    @Test
    fun `test createSummaryListNotification`() {
        val sut = createNotificationCreator()
        val matrixUser = aMatrixUser()
        val result = sut.createSummaryListNotification(
            notificationAccountParams = aNotificationAccountParams(user = matrixUser),
            compatSummary = "compatSummary",
            noisy = false,
            lastMessageTimestamp = 123_456L,
        )
        result.commonAssertions(
            expectedGroup = matrixUser.userId.value,
        )
    }

    @Test
    fun `test createSummaryListNotification noisy`() {
        val sut = createNotificationCreator(
            enterpriseService = FakeEnterpriseService(
                getNoisyNotificationChannelIdResult = { null },
            ),
        )
        val matrixUser = aMatrixUser()
        val result = sut.createSummaryListNotification(
            notificationAccountParams = aNotificationAccountParams(user = matrixUser),
            compatSummary = "compatSummary",
            noisy = true,
            lastMessageTimestamp = 123_456L,
        )
        result.commonAssertions(
            expectedGroup = matrixUser.userId.value,
        )
    }

    @Test
    fun `test createMessagesListNotification`() = runTest {
        val sut = createNotificationCreator()
        val result = sut.createMessagesListNotification(
            notificationAccountParams = aNotificationAccountParams(),
            roomInfo = RoomEventGroupInfo(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                roomDisplayName = "roomDisplayName",
                hasSmartReplyError = false,
                shouldBing = false,
                customSound = null,
                isUpdated = false,
            ),
            threadId = null,
            largeIcon = null,
            lastMessageTimestamp = 123_456L,
            tickerText = "tickerText",
            existingNotification = null,
            imageLoader = FakeImageLoader(),
            events = listOf(aNotifiableMessageEvent()),
        )
        result.commonAssertions()
        assertThat(result.actions?.map { it.title }).isEqualTo(
            listOfNotNull(
                MARK_AS_READ_ACTION_TITLE.takeIf { NotificationConfig.SHOW_MARK_AS_READ_ACTION },
                QUICK_REPLY_ACTION_TITLE.takeIf { NotificationConfig.SHOW_QUICK_REPLY_ACTION },
            )
        )
    }

    @Test
    fun `test createMessagesListNotification when user cannot send message does not add quick reply action`() = runTest {
        val sut = createNotificationCreator()
        val result = sut.createMessagesListNotification(
            notificationAccountParams = aNotificationAccountParams(),
            roomInfo = RoomEventGroupInfo(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                roomDisplayName = "roomDisplayName",
                canSendMessage = false,
            ),
            threadId = null,
            largeIcon = null,
            lastMessageTimestamp = 123_456L,
            tickerText = "tickerText",
            existingNotification = null,
            imageLoader = FakeImageLoader(),
            events = listOf(aNotifiableMessageEvent(canSendMessage = false)),
        )
        result.commonAssertions()
        assertThat(result.actions?.map { it.title }).isEqualTo(
            listOfNotNull(
                MARK_AS_READ_ACTION_TITLE.takeIf { NotificationConfig.SHOW_MARK_AS_READ_ACTION },
            )
        )
    }

    @Test
    fun `test createMessagesListNotification should bing and thread`() = runTest {
        val sut = createNotificationCreator(
            enterpriseService = FakeEnterpriseService(
                getNoisyNotificationChannelIdResult = { null },
            ),
        )
        val result = sut.createMessagesListNotification(
            notificationAccountParams = aNotificationAccountParams(),
            roomInfo = RoomEventGroupInfo(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                roomDisplayName = "roomDisplayName",
                hasSmartReplyError = false,
                shouldBing = true,
                customSound = null,
                isUpdated = false,
            ),
            threadId = A_THREAD_ID,
            largeIcon = null,
            lastMessageTimestamp = 123_456L,
            tickerText = "tickerText",
            existingNotification = null,
            imageLoader = FakeImageLoader(),
            events = listOf(aNotifiableMessageEvent()),
        )
        result.commonAssertions()
    }

    // AGENT-PLATFORM: as iOS (`NotificationContentBuilder.icon`): a thread of a direct chat is «Thread», one of a group «Thread in <room>»
    @Test
    fun `a thread's notification is titled Thread in a direct chat and Thread in the room in a group`() = runTest {
        val sut = createNotificationCreator()
        suspend fun titleOf(isDm: Boolean) = sut.createMessagesListNotification(
            notificationAccountParams = aNotificationAccountParams(),
            roomInfo = RoomEventGroupInfo(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                roomDisplayName = "roomDisplayName",
                isDm = isDm,
                hasSmartReplyError = false,
                shouldBing = false,
                customSound = null,
                isUpdated = false,
            ),
            threadId = A_THREAD_ID,
            largeIcon = null,
            lastMessageTimestamp = 123_456L,
            tickerText = "tickerText",
            existingNotification = null,
            imageLoader = FakeImageLoader(),
            events = listOf(aNotifiableMessageEvent()),
        ).conversationTitle()
        // The fake strings say «test» followed by their arguments
        assertThat(titleOf(isDm = true)).isEqualTo("test")
        assertThat(titleOf(isDm = false)).isEqualTo("testroomDisplayName")
    }

    @Test
    fun `test createMessagesListNotification does not add an event which is already displayed`() = runTest {
        val sut = createNotificationCreator()
        val event = aNotifiableMessageEvent(body = "A message")
        val existingNotification = sut.createRoomNotification(events = listOf(event))
        assertThat(existingNotification.flags and Notification.FLAG_ONLY_ALERT_ONCE).isEqualTo(0)
        val result = sut.createRoomNotification(events = listOf(event), existingNotification = existingNotification)
        assertThat(result.messageTexts()).containsExactly("A message")
        assertThat(result.flags and Notification.FLAG_ONLY_ALERT_ONCE).isNotEqualTo(0)
    }

    @Test
    fun `test createMessagesListNotification adds a new event to the already displayed ones`() = runTest {
        val sut = createNotificationCreator()
        val existingNotification = sut.createRoomNotification(events = listOf(aNotifiableMessageEvent(body = "A message")))
        val result = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "Another message")),
            existingNotification = existingNotification,
        )
        assertThat(result.messageTexts()).containsExactly("A message", "Another message").inOrder()
    }

    @Test
    fun `test createMessagesListNotification adds the smart reply error of an already displayed event`() = runTest {
        val sut = createNotificationCreator()
        val event = aNotifiableMessageEvent(body = "A message").copy(outGoingMessage = true)
        val existingNotification = sut.createRoomNotification(events = listOf(event))
        val result = sut.createRoomNotification(
            events = listOf(event.copy(outGoingMessageFailed = true)),
            existingNotification = existingNotification,
        )
        assertThat(result.messageTexts()).containsExactly("A message", "test").inOrder()
    }

    @Test
    fun `test createMessagesListNotification does not add an image and its caption twice`() = runTest {
        val sut = createNotificationCreator()
        val event = aNotifiableMessageEvent(body = "A caption").copy(
            imageUriString = "aUri",
            imageMimeType = "image/jpeg",
        )
        val existingNotification = sut.createRoomNotification(events = listOf(event))
        assertThat(existingNotification.messageTexts()).containsExactly("test", "A caption").inOrder()
        val result = sut.createRoomNotification(events = listOf(event), existingNotification = existingNotification)
        assertThat(result.messageTexts()).containsExactly("test", "A caption").inOrder()
    }

    @Test
    fun `test createMessagesListNotification for a room not joined by another account is a conversation without account info`() = runTest {
        val sut = createNotificationCreator()
        val result = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent()),
            // Several accounts are signed in, but the room is only joined by one of them
            notificationAccountParams = aNotificationAccountParams(showSessionId = true),
            showSessionId = false,
        )
        assertThat(NotificationCompat.getShortcutId(result)).isEqualTo(createShortcutId(A_SESSION_ID, A_ROOM_ID))
        assertThat(result.subText()).isNull()
        assertThat(result.conversationTitle()).isEqualTo("roomDisplayName")
    }

    @Test
    fun `test createMessagesListNotification for a room joined by another account is not a conversation and shows the account info`() = runTest {
        val sut = createNotificationCreator()
        // AGENT-PLATFORM (1.0.5, Q11): the production label; two accounts show the same name, whatever its case, so the ID shows
        val sessions = listOf(
            aSessionData(sessionId = A_SESSION_ID.value, userDisplayName = "Alice"),
            aSessionData(sessionId = A_SESSION_ID_2.value, userDisplayName = "ALICE"),
        )
        val result = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent()),
            notificationAccountParams = aNotificationAccountParams(
                showSessionId = true,
                accountLabel = sessions.spiralNotificationAccountLabel(A_SESSION_ID), // AGENT-PLATFORM (1.0.5, Q11)
            ),
            showSessionId = true,
        )
        assertThat(NotificationCompat.getShortcutId(result)).isNull()
        assertThat(result.subText()).isEqualTo("\u2066${A_SESSION_ID.value}\u2069") // AGENT-PLATFORM: isolated left to right
        assertThat(result.conversationTitle()).isEqualTo("\u2066${A_SESSION_ID.value}\u2069 · roomDisplayName") // AGENT-PLATFORM: isolated
    }

    // AGENT-PLATFORM (1.0.5, Q11): the account's name, «Olena», rather than its ID, wherever the account is shown.
    @Test
    fun `a room joined by another account shows the account by its name`() = runTest {
        val sut = createNotificationCreator()
        val result = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent()),
            notificationAccountParams = aNotificationAccountParams(showSessionId = true, accountLabel = OLENA_LABEL),
            showSessionId = true,
        )
        assertThat(result.subText()).isEqualTo(OLENA_LABEL)
        assertThat(result.conversationTitle()).isEqualTo("$OLENA_LABEL · roomDisplayName")
    }

    @Test
    fun `the summary and the unregistration notice show the account by its name`() {
        val sut = createNotificationCreator()
        val params = aNotificationAccountParams(showSessionId = true, accountLabel = OLENA_LABEL)
        val summary = sut.createSummaryListNotification(
            notificationAccountParams = params,
            compatSummary = "compatSummary",
            noisy = false,
            lastMessageTimestamp = 123_456L,
        )
        assertThat(summary.subText()).isEqualTo(OLENA_LABEL)
        assertThat(sut.createUnregistrationNotification(params).subText()).isEqualTo(OLENA_LABEL)
    }

    @Test
    fun `test createMessagesListNotification updates the account info of an existing notification`() = runTest {
        val sut = createNotificationCreator()
        val existingNotification = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(body = "A message")),
            showSessionId = false,
        )
        val sharedResult = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "Another message")),
            existingNotification = existingNotification,
            showSessionId = true,
        )
        assertThat(NotificationCompat.getShortcutId(sharedResult)).isNull()
        assertThat(sharedResult.subText()).isEqualTo(ALICE_LABEL) // AGENT-PLATFORM (1.0.5, Q11): the account's saved name
        assertThat(sharedResult.conversationTitle()).isEqualTo("$ALICE_LABEL · roomDisplayName") // AGENT-PLATFORM (1.0.5, Q11)
        val notSharedResult = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "Another message")),
            existingNotification = sharedResult,
            showSessionId = false,
        )
        assertThat(NotificationCompat.getShortcutId(notSharedResult)).isEqualTo(createShortcutId(A_SESSION_ID, A_ROOM_ID))
        assertThat(notSharedResult.subText()).isNull()
        assertThat(notSharedResult.conversationTitle()).isEqualTo("roomDisplayName")
    }

    // AGENT-PLATFORM (1.0.1): a room's notification is updated in place, and the update has its own sound
    @Test
    fun `a message with a sound after a quiet one takes the channel with the sound and alerts`() = runTest {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val quiet = sut.createRoomNotification(events = listOf(aNotifiableMessageEvent(body = "A translation", noisy = false)))
        assertThat(quiet.channelId).isEqualTo(A_QUIET_CHANNEL_ID)
        val result = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "A message", noisy = true)),
            existingNotification = quiet,
        )
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(result.alertsAgain()).isTrue()
        assertThat(result.messageTexts()).containsExactly("A translation", "A message")
    }

    @Test
    fun `a quiet message after one with a sound keeps the channel and doesn't alert again`() = runTest {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val noisy = sut.createRoomNotification(events = listOf(aNotifiableMessageEvent(body = "A message", noisy = true)))
        assertThat(noisy.channelId).isEqualTo(A_CHANNEL_ID)
        val result = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "A translation", noisy = false)),
            existingNotification = noisy,
        )
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(result.alertsAgain()).isFalse()
        assertThat(result.messageTexts()).containsExactly("A message", "A translation")
    }

    @Test
    fun `a message with a sound that is already shown doesn't make a quiet one alert`() = runTest {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val shown = aNotifiableMessageEvent(body = "A message", noisy = true)
        val result = sut.createRoomNotification(
            events = listOf(shown, aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "A translation", noisy = false)),
            existingNotification = sut.createRoomNotification(events = listOf(shown)),
        )
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(result.alertsAgain()).isFalse()
    }

    @Test
    fun `every message with a sound alerts, also after a quiet one in between`() = runTest {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val first = sut.createRoomNotification(events = listOf(aNotifiableMessageEvent(body = "A message", noisy = true)))
        val second = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = AN_EVENT_ID_2, body = "A translation", noisy = false)),
            existingNotification = first,
        )
        val third = sut.createRoomNotification(
            events = listOf(aNotifiableMessageEvent(eventId = EventId("\$third"), body = "Another message", noisy = true)),
            existingNotification = second,
        )
        assertThat(third.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(third.alertsAgain()).isTrue()
    }

    // AGENT-PLATFORM (1.0.1): with the app's PIN one general notification stands for every message; each with a sound is heard
    @Test
    fun `the general notification alerts for every message with a sound`() {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val first = sut.createGeneralNotification(noisy = true)
        val second = sut.createGeneralNotification(noisy = true, existingNotification = first)
        assertThat(second.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(second.alertsAgain()).isTrue()
        assertThat(second.number).isEqualTo(2)
    }

    @Test
    fun `the general notification alerts for a message with a sound after a quiet one`() {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val quiet = sut.createGeneralNotification(noisy = false)
        assertThat(quiet.channelId).isEqualTo(A_QUIET_CHANNEL_ID)
        val result = sut.createGeneralNotification(noisy = true, existingNotification = quiet)
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(result.alertsAgain()).isTrue()
    }

    @Test
    fun `a quiet message leaves the general notification's channel and doesn't alert again`() {
        val sut = createNotificationCreator(notificationChannels = channelsBySound())
        val noisy = sut.createGeneralNotification(noisy = true)
        val result = sut.createGeneralNotification(noisy = false, existingNotification = noisy)
        assertThat(result.channelId).isEqualTo(A_CHANNEL_ID)
        assertThat(result.alertsAgain()).isFalse()
        assertThat(result.number).isEqualTo(2)
    }

    private fun NotificationCreator.createGeneralNotification(noisy: Boolean, existingNotification: Notification? = null) = createFallbackNotification(
        existingNotification = existingNotification,
        notificationAccountParams = aNotificationAccountParams(),
        fallbackNotifiableEvents = listOf(aFallbackNotifiableEvent(noisy = noisy)),
    )

    private fun channelsBySound() = FakeNotificationChannels(
        channelIdForMessage = { _, noisy -> if (noisy) A_CHANNEL_ID else A_QUIET_CHANNEL_ID },
    )

    private fun Notification.alertsAgain() = flags and Notification.FLAG_ONLY_ALERT_ONCE == 0

    private suspend fun NotificationCreator.createRoomNotification(
        events: List<NotifiableMessageEvent>,
        existingNotification: Notification? = null,
        notificationAccountParams: NotificationAccountParams = aNotificationAccountParams(),
        showSessionId: Boolean = false,
    ) = createMessagesListNotification(
        notificationAccountParams = notificationAccountParams,
        roomInfo = RoomEventGroupInfo(
            sessionId = A_SESSION_ID,
            roomId = A_ROOM_ID,
            roomDisplayName = "roomDisplayName",
            hasSmartReplyError = false,
            shouldBing = events.any { it.noisy }, // AGENT-PLATFORM: as RoomGroupMessageCreator
            customSound = null,
            isUpdated = false,
            showSessionId = showSessionId,
        ),
        threadId = null,
        largeIcon = null,
        lastMessageTimestamp = 123_456L,
        tickerText = "tickerText",
        existingNotification = existingNotification,
        imageLoader = FakeImageLoader(),
        events = events,
    )

    private fun Notification.conversationTitle(): String? =
        NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this)?.conversationTitle?.toString()

    // AGENT-PLATFORM (1.0.5, Q11): an account's name as the prefix shows it, isolated in its own direction
    private companion object {
        const val OLENA_LABEL = "\u2068Olena\u2069"
        const val ALICE_LABEL = "\u2068Alice\u2069"
    }

    private fun Notification.subText(): String? = extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT)?.toString()

    private fun Notification.messageTexts(): List<String?> {
        val messagingStyle = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this))
        return messagingStyle.messages.map { it.text?.toString() }
    }

    private fun Notification.commonAssertions(
        expectedGroup: String? = aMatrixUser().userId.value,
        expectedCategory: String? = NotificationCompat.CATEGORY_MESSAGE,
    ) {
        assertThat(contentIntent).isNotNull()
        assertThat(group).isEqualTo(expectedGroup)
        assertThat(category).isEqualTo(expectedCategory)
    }
}

private const val A_CHANNEL_ID = "aChannelId"
private const val A_QUIET_CHANNEL_ID = "aQuietChannelId" // AGENT-PLATFORM

const val MARK_AS_READ_ACTION_TITLE = "MarkAsReadAction"
const val QUICK_REPLY_ACTION_TITLE = "QuickReplyAction"
const val ACCEPT_INVITATION_ACTION_TITLE = "AcceptInvitationAction"
const val REJECT_INVITATION_ACTION_TITLE = "RejectInvitationAction"

fun createNotificationCreator(
    context: Context = RuntimeEnvironment.getApplication(),
    buildMeta: BuildMeta = aBuildMeta(),
    enterpriseService: EnterpriseService = FakeEnterpriseService(),
    notificationChannels: NotificationChannels = createNotificationChannels(enterpriseService),
    bitmapLoader: NotificationBitmapLoader = DefaultNotificationBitmapLoader(
        context = context,
        sdkIntProvider = FakeBuildVersionSdkIntProvider(Build.VERSION_CODES.R),
        initialsAvatarBitmapGenerator = FakeInitialsAvatarBitmapGenerator(),
    ),
    intentProvider: IntentProvider = FakeIntentProvider(), // AGENT-PLATFORM: to read where a tap goes
): NotificationCreator {
    return DefaultNotificationCreator(
        context = context,
        notificationChannels = notificationChannels,
        stringProvider = FakeStringProvider("test"),
        buildMeta = buildMeta,
        pendingIntentFactory = PendingIntentFactory(
            context,
            intentProvider, // AGENT-PLATFORM
            FakeSystemClock(),
            NotificationActionIds(buildMeta),
        ),
        markAsReadActionFactory = MarkAsReadActionFactory(
            context = context,
            actionIds = NotificationActionIds(buildMeta),
            stringProvider = FakeStringProvider(MARK_AS_READ_ACTION_TITLE),
            clock = FakeSystemClock(),
        ),
        quickReplyActionFactory = QuickReplyActionFactory(
            context = context,
            actionIds = NotificationActionIds(buildMeta),
            stringProvider = FakeStringProvider(QUICK_REPLY_ACTION_TITLE),
            clock = FakeSystemClock(),
        ),
        bitmapLoader = bitmapLoader,
        acceptInvitationActionFactory = AcceptInvitationActionFactory(
            context = context,
            actionIds = NotificationActionIds(buildMeta),
            stringProvider = FakeStringProvider(ACCEPT_INVITATION_ACTION_TITLE),
            clock = FakeSystemClock(),
        ),
        rejectInvitationActionFactory = RejectInvitationActionFactory(
            context = context,
            actionIds = NotificationActionIds(buildMeta),
            stringProvider = FakeStringProvider(REJECT_INVITATION_ACTION_TITLE),
            clock = FakeSystemClock(),
        ),
    )
}

fun createNotificationChannels(
    enterpriseService: EnterpriseService = FakeEnterpriseService(),
): NotificationChannels {
    val context = RuntimeEnvironment.getApplication()
    val notificationManagerCompat = NotificationManagerCompat.from(context)
    return DefaultNotificationChannels(
        notificationManager = notificationManagerCompat,
        stringProvider = FakeStringProvider(""),
        context = context,
        enterpriseService = enterpriseService,
        appPreferencesStore = io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore(),
        coroutineDispatchers = CoroutineDispatchers.Default,
    )
}
