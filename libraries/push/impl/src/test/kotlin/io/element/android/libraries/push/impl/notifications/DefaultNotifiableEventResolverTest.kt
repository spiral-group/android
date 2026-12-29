/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.eventformatter.api.SpiralPlainText // AGENT-PLATFORM
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles // AGENT-PLATFORM
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.NotificationResolverException
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.NotificationData
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppActionNotification
import io.element.android.libraries.matrix.api.spiral.posts.SpiralNotifyKind
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EventType
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.GalleryItemType
import io.element.android.libraries.matrix.api.timeline.item.event.GalleryMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.LocationMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_REDACTION_REASON
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_NAME
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SPACE_NAME
import io.element.android.libraries.matrix.test.A_TIMESTAMP
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.A_USER_NAME_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.notification.FakeNotificationService
import io.element.android.libraries.matrix.test.notification.aNotificationData
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPosts
import io.element.android.libraries.push.impl.db.PushRequest
import io.element.android.libraries.push.impl.notifications.fake.FakeNotificationMediaRepo
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.fixtures.aPushRequest
import io.element.android.libraries.push.impl.notifications.model.FallbackNotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.InviteNotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.ResolvedPushEvent
import io.element.android.libraries.push.impl.notifications.model.SimpleNotifiableEvent
import io.element.android.services.toolbox.impl.strings.AndroidStringProvider
import io.element.android.services.toolbox.test.systemclock.A_FAKE_TIMESTAMP
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class DefaultNotifiableEventResolverTest : RobolectricTest() {
    @Test
    fun `resolve event no session`() = runTest {
        val sut = createDefaultNotifiableEventResolver(notificationService = null)
        val result = sut.resolveEvents(A_SESSION_ID, listOf(aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")))
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `resolve fetching failure`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.failure(AN_EXCEPTION)
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `resolve event failure`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(mapOf(AN_EVENT_ID to Result.failure(AN_EXCEPTION)))
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)?.isFailure).isTrue()
    }

    @Test
    fun `resolve event message text`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = TextMessageType(body = "Hello world", formatted = null)
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Hello world")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    // AGENT-PLATFORM: a call summary is a push of any sender's, by its body (W1 § 3, decision 371, as iOS)
    @Test
    @Config(qualifiers = "en")
    fun `a call summary shows in a push, from any sender`() = runTest {
        val summary = """{"kind":"call_summary","summary":"We agreed","decisions":["a"],"action_items":[]}"""
        for (sender in listOf(localAgent, foreignAgent, A_USER_ID_2)) {
            assertWithMessage("$sender").that(noticePush(sender, summary)?.body).isEqualTo(NOTICE_BODY)
        }
        // The same payload under another message type is no call summary, as on iOS: the type comes first
        assertThat(noticePush(foreignAgent, summary, msgType = "org.example.x")).isNull()
    }

    // AGENT-PLATFORM: the operator, 2026-12-27: a note passed to the owner and a change to the account notify, as an ordinary message
    // of the assistant does: the same event as its text with those words, so everything after the resolver treats them alike
    @Test
    @Config(qualifiers = "en")
    fun `a relayed note and the account's security cards show in a push as the assistant's messages`() = runTest {
        for ((facts, words) in notifyingNotices) {
            val expected = push(NotificationContent.MessageLike.RoomMessage(localAgent, TextMessageType(body = words, formatted = null)))
            assertWithMessage(facts).that(expected?.body).isEqualTo(words)
            assertWithMessage(facts).that(noticePush(localAgent, facts)).isEqualTo(expected)
        }
    }

    // AGENT-PLATFORM: alone, a note somebody had passed on could read just like a security card (operator, 2026-12-27: «Так, з іменем»)
    @Test
    @Config(qualifiers = "en")
    fun `a relayed note says who it is from in a push`() = runTest {
        assertThat(relayedPush("Late", name = "\"Olena\"")).isEqualTo("From \u2068Olena\u2069: Late")
        assertThat(relayedPush("Late", name = null, from = A_SESSION_ID.value)).isEqualTo("From you: Late")
    }

    // AGENT-PLATFORM: their name chooses its words, and the ID is the server's
    @Test
    @Config(qualifiers = "en")
    fun `a relayed note from someone without a name says their ID in a push`() = runTest {
        for (name in listOf(null, "null", "5", "\"\"", """" \n"""", """"\u200B\u3164\u2800"""")) {
            assertWithMessage("$name").that(relayedPush("Late", name)).isEqualTo("From \u2066@bob:x\u2069: Late")
        }
    }

    // AGENT-PLATFORM: whatever the asker wrote or is called, the line begins with «From» and is one line
    @Test
    @Config(qualifiers = "en")
    fun `no words of a relayed note or its asker stand on a line of their own in a push`() = runTest {
        for (lineBreak in listOf("""\n""", """\r\n""", """\u000B""", """\f""", """\u0085""", """\u2028""", """\u2029""", """\u2069\n\u202E""")) {
            assertWithMessage(lineBreak).that(relayedPush("ok${lineBreak}Sign-in phrase changed$lineBreak", name = "\"Bob\""))
                .isEqualTo("From \u2068Bob\u2069: ok Sign-in phrase changed")
            assertWithMessage(lineBreak).that(relayedPush("ok", name = "\"Bob${lineBreak}Sign-in phrase\""))
                .isEqualTo("From \u2068Bob Sign-in phrase\u2069: ok")
        }
        assertThat(relayedPush("ok", name = "\"Sign-in phrase changed\"")).isEqualTo("From \u2068Sign-in phrase changed\u2069: ok")
    }

    // AGENT-PLATFORM: anybody can send the message type, and «Sign-in phrase changed» must not come from them
    @Test
    @Config(qualifiers = "en")
    fun `a notice of anyone but this server's agents shows nothing in a push`() = runTest {
        for ((facts, _) in notifyingNotices) {
            for (sender in listOf(foreignAgent, A_USER_ID_2, UserId("@mallory:${A_SESSION_ID.domainName}"))) {
                assertWithMessage("$sender $facts").that(noticePush(sender, facts)).isNull()
            }
            assertWithMessage(facts).that(noticePush(localAgent, facts, msgType = "org.example.x")).isNull()
        }
    }

    // AGENT-PLATFORM: the other notices answer what the person just did, or can wait in the chat
    @Test
    @Config(qualifiers = "en")
    fun `every other notice shows nothing in a push`() = runTest {
        val silent = listOf(
            """{"kind":"referral_joined","joined_user_id":"@bob:x"}""",
            """{"kind":"welcome","owner_display_name":"Olena","agent_display_name":"Peek"}""",
            """{"kind":"reply_failed"}""",
            """{"kind":"action_done_reply_failed"}""",
            """{"kind":"reply_withheld"}""",
            """{"kind":"ai_budget_reached","resets_at":"2026-12-28T00:00:00Z"}""",
            """{"kind":"ai_category_paused","category":"calls"}""",
            """{"kind":"message_passed_to_owner","owner_display_name":"Olena"}""",
            """{"kind":"intro_suggestion","candidate_agent_mxid":"@agent-b:x","summary":"S","suggested_opener":"O"}""",
            """{"kind":"summary_moved_to_dm","room_id":"!r:x"}""",
            """{"kind":"recording_moved_to_dm","room_id":"!r:x"}""",
            """{"kind":"ai_consent_needed","agent_display_name":"Peek"}""",
        )
        val words = SpiralPlainText.Words { _, _ -> "words" }
        for (facts in silent) {
            // It is a notice this build reads, so its kind is what keeps it quiet
            assertWithMessage(facts).that(SpiralPlainText.of(aNotice(facts), localAgent, A_SESSION_ID, SpiralTemplateTitles.None, words)).isNotNull()
            assertWithMessage(facts).that(noticePush(localAgent, facts)).isNull()
        }
    }

    // AGENT-PLATFORM: what this build can't read has no words of its own, and its body is the server's English
    @Test
    @Config(qualifiers = "en")
    fun `a malformed notice, or one of a newer server, shows nothing in a push`() = runTest {
        val unread = listOf(
            """{"kind":"relayed_to_owner"}""",
            """{"kind":"relayed_to_owner","note":" ","from_user_id":"@bob:x","room_id":"!r:x"}""",
            """{"kind":"relayed_to_owner","note":"Late","from_user_id":"bob","room_id":"!r:x"}""",
            """{"kind":"of_a_newer_server"}""",
            """{}""",
            "\"phrase_changed\"",
        )
        for (facts in unread) {
            assertWithMessage(facts).that(noticePush(localAgent, facts)).isNull()
        }
    }

    private val localAgent = UserId("@assistant-alice:${A_SESSION_ID.domainName}")
    private val foreignAgent = UserId("@assistant-bob:elsewhere.org")

    /** Each kind that notifies, with its words. The server isolates a name in a note (U+2068, U+2069), which one line does without. */
    private val notifyingNotices = listOf(
        """{"kind":"relayed_to_owner","note":"\u2068Bob\u2069 will be late","from_user_id":"@bob:x","room_id":"!r:x"}""" to
            "From \u2066@bob:x\u2069: Bob will be late",
        """{"kind":"phrase_changed","device_name":"Pixel 9"}""" to "Sign-in phrase changed",
        """{"kind":"apple_linked"}""" to "Sign in with Apple added",
        """{"kind":"google_linked"}""" to "Sign in with Google added",
        """{"kind":"phone_number_moved"}""" to "Your phone number moved",
    )

    private fun aNotice(facts: String, msgType: String = "com.spiral.notice") = OtherMessageType(msgType, NOTICE_BODY, """{"com.spiral.notice":$facts}""")

    /** The words of a note passed on; [note] and [name] as JSON has them, [name] with its quotes, null when the server gave none. */
    private suspend fun relayedPush(note: String, name: String?, from: String = "@bob:x"): String? {
        val nameFact = name?.let { ""","from_display_name":$it""" }.orEmpty()
        return noticePush(localAgent, """{"kind":"relayed_to_owner","note":"$note","from_user_id":"$from","room_id":"!r:x"$nameFact}""")?.body
    }

    private suspend fun noticePush(sender: UserId, facts: String, msgType: String = "com.spiral.notice"): NotifiableMessageEvent? =
        push(NotificationContent.MessageLike.RoomMessage(sender, aNotice(facts, msgType)))

    /** What [content] is shown as; null when it was left out on purpose, never for another failure. */
    private suspend fun push(content: NotificationContent): NotifiableMessageEvent? {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(mapOf(AN_EVENT_ID to Result.success(aNotificationData(content = content, isNoisy = true)))),
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = checkNotNull(sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request))
        result.exceptionOrNull()?.let { assertThat(it).isEqualTo(NotificationResolverException.EventFilteredOut) }
        return (result.getOrNull() as ResolvedPushEvent.Event?)?.notifiableEvent as NotifiableMessageEvent?
    }

    @Test
    fun `resolve event message text when user cannot send message in the room`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = TextMessageType(body = "Hello world", formatted = null)
                        ),
                        canSendMessage = false,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Hello world", canSendMessage = false)
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    @Config(qualifiers = "en")
    fun `resolve event message with mention`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = TextMessageType(body = "Hello world", formatted = null)
                        ),
                        hasMention = true,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Hello world", hasMentionOrReply = true)
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve HTML formatted event message text takes plain text version`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = TextMessageType(
                                body = "Hello world!",
                                formatted = FormattedBody(
                                    body = "<b>Hello world</b>",
                                    format = MessageFormat.HTML,
                                )
                            )
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Hello world")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve incorrectly formatted event message text uses fallback`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = TextMessageType(
                                body = "Hello world",
                                formatted = FormattedBody(
                                    body = "???Hello world!???",
                                    format = MessageFormat.UNKNOWN,
                                )
                            )
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Hello world")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message audio`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = AudioMessageType("Audio", null, null, MediaSource("url"), null)
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Audio")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message video`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = VideoMessageType("Video", null, null, MediaSource("url"), null)
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Video")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message voice`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = VoiceMessageType("Voice", null, null, MediaSource("url"), null, null)
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Voice message")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message image`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = ImageMessageType("Image", null, null, MediaSource("url"), null),
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Image")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message sticker`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                    mapOf(
                        AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = StickerMessageType("Sticker", null, null, MediaSource("url"), null),
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Sticker")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message file`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = FileMessageType("File", null, null, MediaSource("url"), null),
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "File")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message location`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = LocationMessageType("Location", "geo:1,2", null, null),
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Location")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message notice`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = NoticeMessageType("Notice", null),
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Notice")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve event message emote`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomMessage(
                            senderId = A_USER_ID_2,
                            messageType = EmoteMessageType("is happy", null),
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "* Bob is happy")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve poll`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.Poll(
                            senderId = A_USER_ID_2,
                            question = "A question"
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Poll: A question")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve live location share start`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.StateEvent.BeaconInfo(
                            senderId = A_USER_ID_2,
                        ),
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Started sharing their live location")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve RoomMemberContent invite room`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.StateEvent.RoomMemberContent(
                            userId = A_USER_ID_2,
                            membershipState = RoomMembershipState.INVITE
                        ),
                        isDirect = false,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)?.getOrNull()).isNull()
    }

    @Test
    fun `resolve invite room`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.Invite(
                            senderId = A_USER_ID_2,
                        ),
                        isDirect = false,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            InviteNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                canBeReplaced = true,
                roomName = A_ROOM_NAME,
                noisy = false,
                title = null,
                description = "Bob invited you to join the room",
                type = null,
                timestamp = A_TIMESTAMP,
                soundName = null,
                isRedacted = false,
                isUpdated = false,
            )
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve invite space`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.Invite(
                            senderId = A_USER_ID_2,
                        ),
                        roomDisplayName = A_SPACE_NAME,
                        isDirect = false,
                        isSpace = true,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        // AGENT-PLATFORM: spaces are hidden
        assertThat(result.getEvent(request)?.exceptionOrNull()).isEqualTo(NotificationResolverException.EventFilteredOut)
    }

    @Test
    fun `resolve invite direct`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.Invite(
                            senderId = A_USER_ID_2,
                        ),
                        isDirect = true,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            InviteNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                canBeReplaced = true,
                roomName = A_ROOM_NAME,
                noisy = false,
                title = null,
                description = "Bob invited you to chat",
                type = null,
                timestamp = A_TIMESTAMP,
                soundName = null,
                isRedacted = false,
                isUpdated = false,
            )
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve invite direct, no display name`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.Invite(
                            senderId = A_USER_ID_2,
                        ),
                        isDirect = true,
                        senderDisplayName = null,
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            InviteNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                canBeReplaced = true,
                roomName = A_ROOM_NAME,
                noisy = false,
                title = null,
                description = "@bob:server.org invited you to chat",
                type = null,
                timestamp = A_TIMESTAMP,
                soundName = null,
                isRedacted = false,
                isUpdated = false,
            )
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve invite direct, ambiguous display name`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(
                        aNotificationData(
                        content = NotificationContent.Invite(
                            senderId = A_USER_ID_2,
                        ),
                        isDirect = false,
                        senderIsNameAmbiguous = true,
                    )
                )
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            InviteNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                canBeReplaced = true,
                roomName = A_ROOM_NAME,
                noisy = false,
                title = null,
                // AGENT-PLATFORM: the ambiguous name's ID is isolated left to right
                description = "Bob (\u2066@bob:server.org\u2069) invited you to join the room",
                type = null,
                timestamp = A_TIMESTAMP,
                soundName = null,
                isRedacted = false,
                isUpdated = false,
            )
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve RoomMemberContent knock`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.StateEvent.RoomMemberContent(
                            userId = A_USER_ID_2,
                            membershipState = RoomMembershipState.KNOCK
                        )
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            aNotifiableMessageEvent(body = "Requested to join")
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve RoomMemberContent other`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.StateEvent.RoomMemberContent(
                            userId = A_USER_ID_2,
                            membershipState = RoomMembershipState.JOIN
                        )
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)?.getOrNull()).isNull()
    }

    @Test
    fun `resolve RoomEncrypted`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(AN_EVENT_ID to Result.success(aNotificationData(content = NotificationContent.MessageLike.RoomEncrypted)))
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            FallbackNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                description = "",
                canBeReplaced = true,
                isRedacted = false,
                isUpdated = false,
                noisy = false,
                timestamp = A_FAKE_TIMESTAMP,
                cause = "Unable to decrypt event content",
            )
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve RoomEncrypted noisy`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(
                        aNotificationData(
                            content = NotificationContent.MessageLike.RoomEncrypted,
                            isNoisy = true,
                        )
                    )
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        val expectedResult = ResolvedPushEvent.Event(
            FallbackNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                description = "",
                canBeReplaced = true,
                isRedacted = false,
                isUpdated = false,
                noisy = true,
                timestamp = A_FAKE_TIMESTAMP,
                cause = "Unable to decrypt event content",
            )
        )
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve UnableToResolve`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(AN_EVENT_ID to Result.failure(NotificationResolverException.EventNotFound))
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)).isEqualTo(Result.failure<ResolvedPushEvent?>(NotificationResolverException.EventNotFound))
    }

    // AGENT-PLATFORM: the old call invite is dropped, as on iPhone (W1 § 3)
    @Test
    fun `resolve CallInvite`() = testNoResults(NotificationContent.MessageLike.CallInvite(A_USER_ID_2))

    // AGENT-PLATFORM: W1 § 15.11: a type this app doesn't know and a post still being made show nothing
    @Test
    fun `resolve unknown message types`() {
        testNoResults(NotificationContent.MessageLike.RoomMessage(A_USER_ID_2, OtherMessageType("org.example.custom", "body", "{}")))
        testNoResults(NotificationContent.MessageLike.RoomMessage(A_USER_ID_2, OtherMessageType("com.spiral.app.generating", "Making a post…", "{}")))
        testNoResults(NotificationContent.MessageLike.RoomMessage(A_USER_ID_2, OtherMessageType("com.spiral.app", "an invalid post", "{}")))
    }

    // AGENT-PLATFORM: W1 § 15.11: a post reads as its kind and title, a call summary of this server's agent as its text
    @Test
    @Config(qualifiers = "en")
    fun `resolve a post and a call summary`() = runTest {
        val agent = UserId("@assistant-alice:${A_SESSION_ID.domainName}")
        val summary = """{"com.spiral.notice":{"kind":"call_summary","summary":"We agreed","decisions":["a"],"action_items":[]}}"""
        val cases = listOf(
            NotificationContent.MessageLike.RoomMessage(
                A_USER_ID_2,
                InteractivePostMessageType("b", "tpl-a", "1", "Tic tac", "1:1", "matrix", "sha256", MediaSource("url")),
            ) to "Interactive, Tic tac",
            // A post sent from the catalogue, in the reader's language (I7 § 2.5)
            NotificationContent.MessageLike.RoomMessage(
                A_USER_ID_2,
                InteractivePostMessageType("b", "tpl-poll", "1", "Poll", "1:1", "matrix", "sha256", MediaSource("url")),
            ) to "Interactive, Опитування",
            NotificationContent.MessageLike.RoomMessage(agent, OtherMessageType("com.spiral.notice", "Call summary: we agreed", summary)) to
                "Call summary: we agreed",
        )
        for ((content, expected) in cases) {
            val sut = createDefaultNotifiableEventResolver(
                notificationResult = Result.success(mapOf(AN_EVENT_ID to Result.success(aNotificationData(content = content)))),
                templateTitles = { appId -> "Опитування".takeIf { appId == "tpl-poll" } },
            )
            val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
            val event = sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request)?.getOrNull() as ResolvedPushEvent.Event
            assertThat((event.notifiableEvent as NotifiableMessageEvent).body).isEqualTo(expected)
        }
    }

    // AGENT-PLATFORM: a push that wakes the process before any screen has the catalogue's titles too: they are read first (I7 § 2.5)
    @Test
    @Config(qualifiers = "en")
    fun `a push resolved before any screen started gets the catalogue's title`() = runTest {
        val titles = object : SpiralTemplateTitles {
            var isRead = false

            override fun title(appId: String) = "Опитування".takeIf { isRead && appId == "tpl-poll" }

            override suspend fun ready() {
                isRead = true
            }
        }
        val content = NotificationContent.MessageLike.RoomMessage(
            A_USER_ID_2,
            InteractivePostMessageType("b", "tpl-poll", "1", "Poll", "1:1", "matrix", "sha256", MediaSource("url")),
        )
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(mapOf(AN_EVENT_ID to Result.success(aNotificationData(content = content)))),
            templateTitles = titles,
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")

        val event = sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request)?.getOrNull() as ResolvedPushEvent.Event

        assertThat((event.notifiableEvent as NotifiableMessageEvent).body).isEqualTo("Interactive, Опитування")
    }

    // AGENT-PLATFORM: A13 § 9.3: «your move» is one notification of its sender, with the room and the post; what is dropped shows nothing
    @Test
    @Config(qualifiers = "en")
    fun `resolve a move and a dropped event`() = runTest {
        val sut = moveResolver(SpiralAppActionNotification(SpiralNotifyKind.Turn, "placed O", "\$post"))
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        // AGENT-PLATFORM
        val event = (sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request)?.getOrNull() as ResolvedPushEvent.Event).notifiableEvent
        assertThat(event).isEqualTo(
            SimpleNotifiableEvent(
                sessionId = A_SESSION_ID,
                roomId = A_ROOM_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                noisy = true, // AGENT-PLATFORM
                title = A_USER_NAME_2,
                description = "Your move · placed O",
                type = SPIRAL_ACTION_EVENT_TYPE,
                timestamp = A_TIMESTAMP,
                soundName = null,
                canBeReplaced = true, // AGENT-PLATFORM
                subText = A_ROOM_NAME,
                postEventId = EventId("\$post"),
            )
        )
        testNoResults(NotificationContent.Dropped)
    }

    // AGENT-PLATFORM: W9 § 4.9: `<kind> · <line>`, the kind alone without a line, the line alone for a mention, its words without one
    @Test
    @Config(qualifiers = "en")
    fun `a move's words`() = runTest {
        assertThat(moveBody(SpiralAppActionNotification(SpiralNotifyKind.Record, "emm2 · 42", "\$post"))).isEqualTo("Your record was beaten · emm2 · 42")
        assertThat(moveBody(SpiralAppActionNotification(SpiralNotifyKind.Challenge, null, "\$post"))).isEqualTo("You are challenged")
        assertThat(moveBody(SpiralAppActionNotification(SpiralNotifyKind.Mention, "Look at this", "\$post"))).isEqualTo("Look at this")
        assertThat(moveBody(SpiralAppActionNotification(SpiralNotifyKind.Mention, null, "\$post"))).isEqualTo("You were mentioned")
        assertThat(moveBody(SpiralAppActionNotification(SpiralNotifyKind.Result, "Draw", "\$post"))).isEqualTo("Game over · Draw")
    }

    // AGENT-PLATFORM: the line may start with a digit, and a «·» beside a Persian one reads as a zero
    @Test
    @Config(qualifiers = "fa")
    fun `a move's words join with the language's separator`() = runTest {
        val body = moveBody(SpiralAppActionNotification(SpiralNotifyKind.Turn, "3 in a row", "\$post"))
        assertThat(body).endsWith("\u060C 3 in a row")
        assertThat(body).doesNotContain("\u00B7")
    }

    // AGENT-PLATFORM: W9 § 4.9: only an action the fold takes as one pushes; a fold that fails says nothing either
    @Test
    @Config(qualifiers = "en")
    fun `an action the fold doesn't push, or can't read, shows nothing`() = runTest {
        for (answer in listOf(Result.success(null), Result.failure(IllegalStateException("panic")))) {
            val sut = moveResolver(answer)
            val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
            assertThat(sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request)?.getOrNull()).isNull()
        }
    }

    // AGENT-PLATFORM: the fold picks the line for the language Spiral's strings are read in, English where they fall back to it
    @Test
    @Config(qualifiers = "uk")
    fun `a move's line is asked for in the strings' language`() = runTest {
        assertThat(moveLanguage()).isEqualTo("uk")
    }

    // Indonesian: the old code `in` of its resources is the line's `id`
    @Test
    @Config(qualifiers = "in")
    fun `a move's line in Indonesian is asked for as id`() = runTest {
        assertThat(moveLanguage()).isEqualTo("id")
    }

    @Test
    @Config(qualifiers = "sw")
    fun `a move's line is asked for in English where the strings fall back to English`() = runTest {
        assertThat(moveLanguage()).isEqualTo("en")
    }

    private val moveRaw = """{"type":"com.spiral.app.action","sender":"${A_USER_ID_2.value}","content":{}}"""

    private suspend fun moveLanguage(): String {
        var asked: Triple<String, UserId, String>? = null
        val sut = moveResolver { raw, receiver, language ->
            asked = Triple(raw, receiver, language)
            Result.success(SpiralAppActionNotification(SpiralNotifyKind.Turn, "x", "\$post"))
        }
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        sut.resolveEvents(A_SESSION_ID, listOf(request))
        val (raw, receiver, language) = asked!!
        assertThat(raw).isEqualTo(moveRaw)
        assertThat(receiver).isEqualTo(A_SESSION_ID)
        return language
    }

    private suspend fun moveBody(notification: SpiralAppActionNotification): String {
        val sut = moveResolver(notification)
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val event = sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request)?.getOrNull() as ResolvedPushEvent.Event
        return (event.notifiableEvent as SimpleNotifiableEvent).description
    }

    private fun moveResolver(notification: SpiralAppActionNotification) = moveResolver(Result.success(notification))

    private fun moveResolver(answer: Result<SpiralAppActionNotification?>) = moveResolver { _, _, _ -> answer }

    private fun moveResolver(actionNotification: (String, UserId, String) -> Result<SpiralAppActionNotification?>): DefaultNotifiableEventResolver {
        return createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(
                        aNotificationData(content = NotificationContent.MessageLike.SpiralAction(A_USER_ID_2, moveRaw), isNoisy = true)
                    )
                )
            ),
            spiralAppPosts = FakeSpiralAppPosts(actionNotificationResult = actionNotification),
        )
    }

    // AGENT-PLATFORM: W1 § 3: a gallery without a caption says how many it shares
    @Test
    @Config(qualifiers = "en")
    fun `resolve a gallery without a caption`() = runTest {
        val items = List(3) { GalleryItemType.Other("m.file", "f") }
        for ((body, expected) in listOf("" to "Shared 3 attachments", "Our trip" to "Our trip")) {
            val sut = createDefaultNotifiableEventResolver(
                notificationResult = Result.success(
                    mapOf(
                        AN_EVENT_ID to Result.success(aNotificationData(
                            content = NotificationContent.MessageLike.RoomMessage(A_USER_ID_2, GalleryMessageType(body, null, items)),
                        ))
                    )
                )
            )
            val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase") // AGENT-PLATFORM
            val event = sut.resolveEvents(A_SESSION_ID, listOf(request)).getEvent(request)?.getOrNull() as ResolvedPushEvent.Event
            assertThat((event.notifiableEvent as NotifiableMessageEvent).body).isEqualTo(expected)
        }
    }

    @Test
    fun `resolve CallNotify - goes through CallNotificationEventResolver`() = runTest {
        val callNotificationEventResolver = FakeCallNotificationEventResolver()
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RtcNotification(
                            A_USER_ID_2,
                            RtcNotificationType.NOTIFY,
                            CallIntent.VIDEO,
                            0
                        ),
                    ))
                )
            ),
            callNotificationEventResolver = callNotificationEventResolver,
        )
        val expectedResult = ResolvedPushEvent.Event(
            NotifiableMessageEvent(
                sessionId = A_SESSION_ID,
                eventId = AN_EVENT_ID,
                editedEventId = null,
                noisy = true,
                timestamp = A_TIMESTAMP,
                senderDisambiguatedDisplayName = A_USER_NAME_2,
                senderId = A_USER_ID_2,
                body = "📹 Incoming call",
                roomId = A_ROOM_ID,
                threadId = null,
                roomName = A_ROOM_NAME,
                canBeReplaced = false,
                isRedacted = false,
                imageUriString = null,
                imageMimeType = null,
                type = EventType.RTC_NOTIFICATION,
            )
        )
        callNotificationEventResolver.resolveEventLambda = { _, _, _ -> Result.success(expectedResult.notifiableEvent) }
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
        assertThat(callNotificationEventResolver.landedAt).isEqualTo(request.pushDate) // AGENT-PLATFORM
    }

    @Test
    fun `resolve RoomRedaction`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomRedaction(
                            AN_EVENT_ID_2,
                            A_REDACTION_REASON,
                        )
                    ))
                )
            )
        )
        val expectedResult = ResolvedPushEvent.Redaction(
            sessionId = A_SESSION_ID,
            roomId = A_ROOM_ID,
            redactedEventId = AN_EVENT_ID_2,
            reason = A_REDACTION_REASON,
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)).isEqualTo(Result.success(expectedResult))
    }

    @Test
    fun `resolve RoomRedaction with null redactedEventId is filtered out`() = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(
                    AN_EVENT_ID to Result.success(aNotificationData(
                        content = NotificationContent.MessageLike.RoomRedaction(
                            null,
                            A_REDACTION_REASON,
                        )
                    ))
                )
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)?.getOrNull()).isNull()
        assertThat(result.getEvent(request)?.exceptionOrNull()).isEqualTo(NotificationResolverException.EventFilteredOut)
    }

    @Test
    fun `resolve null cases`() {
        testNoResults(NotificationContent.MessageLike.CallAnswer)
        testNoResults(NotificationContent.MessageLike.CallHangup)
        testNoResults(NotificationContent.MessageLike.CallCandidates)
        testNoResults(NotificationContent.MessageLike.KeyVerificationReady)
        testNoResults(NotificationContent.MessageLike.KeyVerificationStart)
        testNoResults(NotificationContent.MessageLike.KeyVerificationCancel)
        testNoResults(NotificationContent.MessageLike.KeyVerificationAccept)
        testNoResults(NotificationContent.MessageLike.KeyVerificationKey)
        testNoResults(NotificationContent.MessageLike.KeyVerificationMac)
        testNoResults(NotificationContent.MessageLike.KeyVerificationDone)
        testNoResults(NotificationContent.MessageLike.ReactionContent(relatedEventId = AN_EVENT_ID_2.value))
        testNoResults(NotificationContent.MessageLike.Sticker)
        testNoResults(NotificationContent.MessageLike.Beacon)
        testNoResults(NotificationContent.StateEvent.PolicyRuleRoom)
        testNoResults(NotificationContent.StateEvent.PolicyRuleServer)
        testNoResults(NotificationContent.StateEvent.PolicyRuleUser)
        testNoResults(NotificationContent.StateEvent.RoomAvatar)
        testNoResults(NotificationContent.StateEvent.RoomCanonicalAlias)
        testNoResults(NotificationContent.StateEvent.RoomCreate)
        testNoResults(NotificationContent.StateEvent.RoomEncryption)
        testNoResults(NotificationContent.StateEvent.RoomGuestAccess)
        testNoResults(NotificationContent.StateEvent.RoomHistoryVisibility)
        testNoResults(NotificationContent.StateEvent.RoomJoinRules)
        testNoResults(NotificationContent.StateEvent.RoomName)
        testNoResults(NotificationContent.StateEvent.RoomPinnedEvents)
        testNoResults(NotificationContent.StateEvent.RoomPowerLevels)
        testNoResults(NotificationContent.StateEvent.RoomServerAcl)
        testNoResults(NotificationContent.StateEvent.RoomThirdPartyInvite)
        testNoResults(NotificationContent.StateEvent.RoomTombstone)
        testNoResults(NotificationContent.StateEvent.RoomTopic(""))
        testNoResults(NotificationContent.StateEvent.SpaceChild)
        testNoResults(NotificationContent.StateEvent.SpaceParent)
    }

    private fun testNoResults(content: NotificationContent) = runTest {
        val sut = createDefaultNotifiableEventResolver(
            notificationResult = Result.success(
                mapOf(AN_EVENT_ID to Result.success(aNotificationData(content = content)))
            )
        )
        val request = aPushRequest(A_SESSION_ID, A_ROOM_ID, AN_EVENT_ID, "firebase")
        val result = sut.resolveEvents(A_SESSION_ID, listOf(request))
        assertThat(result.getEvent(request)?.getOrNull()).isNull()
    }

    private fun Result<Map<PushRequest, Result<ResolvedPushEvent>>>.getEvent(
        request: PushRequest
    ): Result<ResolvedPushEvent>? {
        return getOrNull()?.get(request)
    }

    private fun createDefaultNotifiableEventResolver(
        notificationService: FakeNotificationService? = FakeNotificationService(),
        notificationResult: Result<Map<EventId, Result<NotificationData>>> = Result.success(emptyMap()),
        callNotificationEventResolver: FakeCallNotificationEventResolver = FakeCallNotificationEventResolver(),
        spiralAppPosts: FakeSpiralAppPosts = FakeSpiralAppPosts(), // AGENT-PLATFORM
        templateTitles: SpiralTemplateTitles = SpiralTemplateTitles.None, // AGENT-PLATFORM
    ): DefaultNotifiableEventResolver {
        val context = RuntimeEnvironment.getApplication() as Context
        notificationService?.givenGetNotificationsResult(notificationResult)
        val matrixClientProvider = FakeMatrixClientProvider(getClient = {
            if (notificationService == null) {
                Result.failure(IllegalStateException("Client not found"))
            } else {
                Result.success(FakeMatrixClient(notificationService = notificationService))
            }
        })
        val notificationMediaRepoFactory = NotificationMediaRepo.Factory {
            FakeNotificationMediaRepo()
        }
        return DefaultNotifiableEventResolver(
            stringProvider = AndroidStringProvider(context.resources),
            matrixClientProvider = matrixClientProvider,
            notificationMediaRepoFactory = notificationMediaRepoFactory,
            context = context,
            permalinkParser = FakePermalinkParser(),
            callNotificationEventResolver = callNotificationEventResolver,
            fallbackNotificationFactory = FallbackNotificationFactory(
                clock = FakeSystemClock(),
            ),
            featureFlagService = FakeFeatureFlagService(),
            spiralAppPosts = spiralAppPosts, // AGENT-PLATFORM
            templateTitles = templateTitles, // AGENT-PLATFORM
        )
    }
}

/** A notice's fallback, which only a call summary is shown by. */
private const val NOTICE_BODY = "The server's own words"
