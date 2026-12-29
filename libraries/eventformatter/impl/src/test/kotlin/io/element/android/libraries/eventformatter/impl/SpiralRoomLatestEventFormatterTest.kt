/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.impl

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.roomlist.SpiralMoveLine
import io.element.android.libraries.matrix.api.roomlist.SpiralMoveSender
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.FailedToParseMessageLikeContent
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.api.timeline.item.event.UtdCause
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.media.aMediaSource
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.matrix.test.room.aLocalLatestEvent
import io.element.android.libraries.matrix.test.room.aRemoteLatestEvent
import io.element.android.libraries.matrix.test.timeline.aProfileDetails
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.toolbox.impl.strings.AndroidStringProvider
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.json.JSONObject
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/** A vector for each kind of W10 § 5.2, with a chat of two, a group, and an own message. */
@Config(qualifiers = "en")
class SpiralRoomLatestEventFormatterTest : RobolectricTest() {
    @Test
    fun `every call started, whoever declined it`() {
        listOf(emptyList(), listOf(A_USER_ID), listOf(bob)).forEach { declinedBy ->
            assertTexts(
                content = CallNotifyContent(CallIntent.AUDIO, declinedBy, activeMembers = emptyList(), isJoined = false, callStartTsMillis = null),
                text = "Call started",
            )
        }
    }

    @Test
    fun `a call reads how Rust says it went, the length after a dot, with no sender prefix in any room`() {
        val formatter = createFormatter()
        val cases = listOf(
            aCall(SpiralCall.Outcome.Missed) to "Missed call",
            aCall(SpiralCall.Outcome.Answered(lengthSecs = 89)) to "Incoming call · 1m",
            aCall(SpiralCall.Outcome.Answered(lengthSecs = 1458), SpiralCall.Direction.Outgoing) to "Outgoing call · 24m",
            aCall(SpiralCall.Outcome.Answered(lengthSecs = null)) to "Incoming call",
            aCall(SpiralCall.Outcome.Cancelled, SpiralCall.Direction.Outgoing) to "Cancelled call",
            aCall(SpiralCall.Outcome.Declined(isByMe = true)) to "You declined a call",
            aCall(SpiralCall.Outcome.Declined(isByMe = false), SpiralCall.Direction.Outgoing) to "Call declined",
            aCall(SpiralCall.Outcome.Group(lengthSecs = 725, isOwnJoined = false)) to "Group call · 12m",
            aCall(SpiralCall.Outcome.GroupDeclined(isByMe = true)) to "Call ended",
            aCall(SpiralCall.Outcome.Ended) to "Call ended",
            aCall(SpiralCall.Outcome.Group(lengthSecs = 725, isOwnJoined = false)).copy(isMissed = true) to "Missed group call · 12m",
            aCall(SpiralCall.Outcome.GroupDeclined(isByMe = false)).copy(isMissed = true) to "Missed group call",
            aCall(SpiralCall.Outcome.Ended).copy(isMissed = true) to "Missed group call",
            aCall(running(isCallerAlone = true)) to "\u2068Bob\u2069 started a call",
            aCall(running(isCallerAlone = true, isOwnInCall = true), SpiralCall.Direction.Outgoing) to "Outgoing call",
            aCall(running(isCallerAlone = false)) to "Call in progress",
            aCall(running(isGroup = true)) to "Group call in progress",
        )
        cases.forEach { (call, text) ->
            listOf(true, false).forEach { isDmRoom ->
                val isOwn = call.direction == SpiralCall.Direction.Outgoing
                val event = aRemoteLatestEvent(
                    senderId = if (isOwn) A_USER_ID else bob,
                    senderProfile = aProfileDetails("Bob"),
                    content = aRing,
                    isOwn = isOwn,
                    spiralCall = call,
                )
                assertWithMessage("$call, a DM: $isDmRoom").that(formatter.format(event, isDmRoom = isDmRoom).toString()).isEqualTo(text)
            }
        }
    }

    // Review: the length's units are the app's language, as its words are, whatever the JVM's default says
    @Test
    @Config(qualifiers = "uk")
    fun `a call's length is in the app's language`() {
        val default = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val event = aRemoteLatestEvent(
                senderId = bob,
                senderProfile = aProfileDetails("Bob"),
                content = aRing,
                spiralCall = aCall(SpiralCall.Outcome.Answered(lengthSecs = 89)),
            )
            assertThat(createFormatter().format(event, isDmRoom = true).toString()).isEqualTo("Вхідний дзвінок · 1\u00A0хв")
        } finally {
            Locale.setDefault(default)
        }
    }

    // RELEASE-1.0.5: a Persian length's digits are Persian, and a «·» beside «۱» reads as one; the language's separator (iOS's string)
    @Test
    @Config(qualifiers = "fa")
    fun `a call's length is joined by the language's separator`() {
        val resources = (RuntimeEnvironment.getApplication() as Context).resources
        val event = aRemoteLatestEvent(
            senderId = bob,
            senderProfile = aProfileDetails("Bob"),
            content = aRing,
            spiralCall = aCall(SpiralCall.Outcome.Answered(lengthSecs = 89)),
        )
        val title = resources.getString(SpiralStrings.screen_native_call_tile_incoming)
        val length = SpiralCallWords.listLengthText(89.seconds, resources.configuration.locales[0])
        assertThat(createFormatter().format(event, isDmRoom = true).toString()).isEqualTo("$title\u060C $length")
    }

    @Test
    fun `my own ring, still sending, reads as Rust's answer too`() {
        val event = aLocalLatestEvent(
            content = aRing,
            isSending = true,
            spiralCall = aCall(running(isCallerAlone = true, isOwnInCall = true), SpiralCall.Direction.Outgoing),
        )
        listOf(true, false).forEach { isDmRoom ->
            assertThat(createFormatter().format(event, isDmRoom = isDmRoom).toString()).isEqualTo("Outgoing call")
        }
    }

    // call-outcome.json's answers (the SDK's, 1.0.5) as the row draws them: in the tile's own words, as iOS's tests word them, with the
    // length the vectors give
    @Test
    fun `every call-outcome vector's row reads in the tile's words`() {
        val bytes = File(CALL_VECTORS).readBytes()
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(CALL_VECTORS_SHA256)
        val cases = JSONObject(bytes.decodeToString()).getJSONArray("facts_cases")
        assertThat(cases.length()).isEqualTo(75)
        val formatter = createFormatter()
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val expect = case.getJSONObject("expect")
            val call = expect.toCall()
            val event = aRemoteLatestEvent(senderId = bob, senderProfile = aProfileDetails("Bob"), content = aRing, spiralCall = call)
            val wanted = rowWords(expect)
            assertWithMessage(case.getString("name")).that(formatter.format(event, isDmRoom = case.getJSONObject("facts").getBoolean("is_dm")).toString())
                .isEqualTo(wanted)
            // The missed look is `is_missed`'s alone, never the outcome's
            val isMissed = expect.getBoolean("is_missed")
            assertWithMessage("${case.getString("name")}: colour").that(SpiralCallWords.tone(call) == SpiralCallWords.Tone.Critical).isEqualTo(isMissed)
            assertWithMessage("${case.getString("name")}: icon").that(SpiralCallWords.icon(call) == SpiralCallWords.Icon.Missed).isEqualTo(isMissed)
        }
    }

    /** The words iOS's vector test expects of each outcome, with Rust's length. */
    private fun rowWords(expect: JSONObject): String {
        val outcome = expect.getString("outcome")
        // Rust's length, as the vectors give it: the test words it as the lists do
        val length = if (expect.has("length_secs") && !expect.isNull("length_secs")) lengthInWords(expect.getLong("length_secs")) else null
        val isOutgoing = expect.getString("direction") == "outgoing"
        val title = when (outcome) {
            // Who rang, and no more
            "ringing" -> "\u2068Bob\u2069 started a call"
            "declined" -> if (expect.getBoolean("by_me")) "You declined a call" else "Call declined"
            "group_declined", "ended" -> if (expect.getBoolean("is_missed")) "Missed group call" else "Call ended"
            "missed" -> "Missed call"
            "cancelled" -> "Cancelled call"
            "answered" -> if (isOutgoing) "Outgoing call" else "Incoming call"
            "group" -> if (expect.getBoolean("is_missed")) "Missed group call" else "Group call"
            "running" -> when {
                expect.getBoolean("is_group") -> "Group call in progress"
                expect.getBoolean("caller_alone") -> if (isOutgoing) "Outgoing call" else "\u2068Bob\u2069 started a call"
                else -> "Call in progress"
            }
            else -> error("an outcome the vectors don't define: $outcome")
        }
        return listOfNotNull(title, length.takeIf { outcome == "answered" || outcome == "group" }).joinToString(" · ")
    }

    /** As the lists have it: whole minutes, and seconds only under one. */
    private fun lengthInWords(secs: Long): String =
        listOfNotNull(
            (secs / 3600).takeIf { it > 0 }?.let { "${it}h" },
            (secs / 60 % 60).takeIf { it > 0 }?.let { "${it}m" },
            secs.takeIf { it < 60 }?.let { "${it}s" },
        ).joinToString("\u00A0")

    private fun JSONObject.toCall(): SpiralCall {
        fun longOrNull(key: String) = if (isNull(key)) null else getLong(key)
        return SpiralCall(
            outcome = when (val outcome = getString("outcome")) {
                "running" -> SpiralCall.Outcome.Running(
                    startedMillis = longOrNull("started_ts"),
                    isGroup = getBoolean("is_group"),
                    isCallerAlone = getBoolean("caller_alone"),
                    isOwnInCall = getBoolean("own_in_call"),
                    canJoin = getBoolean("can_join"),
                )
                "ringing" -> SpiralCall.Outcome.Ringing
                "declined" -> SpiralCall.Outcome.Declined(getBoolean("by_me"))
                "missed" -> SpiralCall.Outcome.Missed
                "cancelled" -> SpiralCall.Outcome.Cancelled
                "answered" -> SpiralCall.Outcome.Answered(longOrNull("length_secs"))
                "group" -> SpiralCall.Outcome.Group(longOrNull("length_secs"), getBoolean("own_joined"))
                "group_declined" -> SpiralCall.Outcome.GroupDeclined(getBoolean("by_me"))
                "ended" -> SpiralCall.Outcome.Ended
                else -> error("an outcome the vectors don't define: $outcome")
            },
            kind = if (getString("kind") == "voice") SpiralCall.Kind.Voice else SpiralCall.Kind.Video,
            direction = if (getString("direction") == "outgoing") SpiralCall.Direction.Outgoing else SpiralCall.Direction.Incoming,
            isMissed = getBoolean("is_missed"),
            ringsUntilMillis = if (optBoolean("rings")) 30_000 else null,
        )
    }

    private val aRing = CallNotifyContent(CallIntent.AUDIO, emptyList(), activeMembers = emptyList(), isJoined = false, callStartTsMillis = null)

    private fun aCall(outcome: SpiralCall.Outcome, direction: SpiralCall.Direction = SpiralCall.Direction.Incoming) =
        SpiralCall(outcome, SpiralCall.Kind.Voice, direction, isMissed = outcome == SpiralCall.Outcome.Missed, ringsUntilMillis = null)

    private fun running(isGroup: Boolean = false, isCallerAlone: Boolean = false, isOwnInCall: Boolean = false) =
        SpiralCall.Outcome.Running(null, isGroup, isCallerAlone, isOwnInCall, canJoin = true)

    @Test
    fun `an undecryptable message says why where iOS does`() {
        val waiting = "Waiting for this message"
        mapOf(
            UtdCause.SentBeforeWeJoined to "You don't have access to this message",
            UtdCause.VerificationViolation to "Sender's verified digital identity was reset",
            UtdCause.UnsignedDevice to "Sent from an insecure device",
            UtdCause.UnknownDevice to "Sent from an insecure device",
            UtdCause.Unknown to waiting,
            UtdCause.HistoricalMessageAndBackupIsDisabled to waiting,
            UtdCause.HistoricalMessageAndDeviceIsUnverified to waiting,
            UtdCause.WithheldUnverifiedOrInsecureDevice to waiting,
            UtdCause.WithheldBySender to waiting,
        ).forEach { (cause, text) ->
            assertTexts(anUndecryptable(UnableToDecryptContent.Data.MegolmV1AesSha2("session", cause)), text)
        }
        assertTexts(anUndecryptable(UnableToDecryptContent.Data.Unknown), waiting)
        assertTexts(anUndecryptable(UnableToDecryptContent.Data.OlmV1Curve25519AesSha2("key")), waiting)
    }

    @Test
    fun `the rest is Element's`() {
        assertTexts(aMessage(TextMessageType("Hello", null)), "Hello")
        // An agent's Markdown is not rendered
        assertTexts(aMessage(TextMessageType("**Hello**", null)), "**Hello**")
        assertTexts(aMessage(NoticeMessageType("A notice", null)), "A notice")
        assertTexts(
            aMessage(ImageMessageType("a.jpg", "a caption", null, aMediaSource(url = "url"), null)),
            "Image: a caption",
        )
        assertTexts(RedactedContent(threadInfo = null), "Message removed")
        assertTexts(FailedToParseMessageLikeContent("", ""), "Unsupported event")
    }

    @Test
    fun `a post, a draft and a notice are their body until they are known`() {
        listOf("com.spiral.app", "com.spiral.app.draft", "com.spiral.notice", "com.example.other").forEach { type ->
            assertTexts(aMessage(OtherMessageType(type, "The body")), "The body")
        }
    }

    @Test
    fun `an agent's tools change is the timeline's row, with no sender prefix in any room`() {
        val row = ToolsRow(
            lines = listOf(
                ToolsRowLine.TurnedOn(isByYou = false, tool = ToolLabel(RoomToolKind.Correct, language = null)),
                ToolsRowLine.Snapshot(listOf(ToolLabel(RoomToolKind.Translate, language = "uk"), ToolLabel(RoomToolKind.Summarize, language = null))),
            ),
            isByYou = false,
        )
        val text = "Bob turned on Fix spelling & grammar\nBob: Translate → Ukrainian · Summarise"
        val formatter = createFormatter()
        listOf(true, false).forEach { isDmRoom ->
            val event = aRemoteLatestEvent(senderId = bob, senderProfile = aProfileDetails("Bob"), content = toolsState, spiralRow = row)
            assertThat(formatter.format(event, isDmRoom = isDmRoom).toString()).isEqualTo(text)
        }
    }

    @Test
    @Config(qualifiers = "fa")
    fun `an agent's tools are a list in the language's separator`() {
        val tools = listOf(ToolLabel(RoomToolKind.Translate, language = "uk"), ToolLabel(RoomToolKind.Summarize, language = null))
        val event = aRemoteLatestEvent(
            senderId = bob,
            senderProfile = aProfileDetails("Bob"),
            content = toolsState,
            spiralRow = ToolsRow(lines = listOf(ToolsRowLine.Snapshot(tools)), isByYou = false),
        )
        val text = createFormatter().format(event, isDmRoom = true).toString()
        assertThat(text).contains("\u060C ")
        assertThat(text).doesNotContain("\u00B7")
    }

    @Test
    fun `a tools event the SDK draws no row for is Element's line`() {
        val event = aRemoteLatestEvent(senderId = bob, senderProfile = aProfileDetails("Bob"), content = toolsState, spiralRow = null)
        assertThat(createFormatter().format(event, isDmRoom = true)).isEqualTo(
            createFormatter().format(aRemoteLatestEvent(senderId = bob, senderProfile = aProfileDetails("Bob"), content = toolsState), isDmRoom = true)
        )
        assertThat(createFormatter().format(event, isDmRoom = true)?.toString().orEmpty()).doesNotContain("turned on")
    }

    @Test
    fun `a post's move is the SDK's line, after the mover as the SDK names them in every room, You for one's own`() {
        val formatter = createFormatter()
        val line = "Played e4"
        fun move(sender: SpiralMoveSender?) =
            aRemoteLatestEvent(senderId = bob, senderProfile = aProfileDetails("Bob"), content = UnknownContent, spiralMoveLine = SpiralMoveLine(line, sender))

        // Rust's name as it comes: isolated FSI…PDI, nothing added (no second isolate, no fallback of the app's)
        val named = SpiralMoveSender(bob, "\u2068Bob\u2069", isOwn = false)
        assertThat(formatter.format(move(named), isDmRoom = false).toString()).isEqualTo("\u2068Bob\u2069: $line")
        // In a DM too (spiral.21, operator 2026-12-08): the SDK names the mover there, and the app draws them
        assertThat(formatter.format(move(named), isDmRoom = true).toString()).isEqualTo("\u2068Bob\u2069: $line")
        val rtl = SpiralMoveSender(bob, "\u2068ساره\u2069", isOwn = false)
        assertThat(formatter.format(move(rtl), isDmRoom = false).toString()).isEqualTo("\u2068ساره\u2069: $line")
        val ambiguous = SpiralMoveSender(bob, "\u2068Bob \u2066@bob:domain\u2069\u2069", isOwn = false)
        assertThat(formatter.format(move(ambiguous), isDmRoom = false).toString()).isEqualTo("\u2068Bob \u2066@bob:domain\u2069\u2069: $line")
        assertThat(formatter.format(move(SpiralMoveSender(A_USER_ID, "\u2068Me\u2069", isOwn = true)), isDmRoom = false).toString())
            .isEqualTo("You: $line")
        // Whom to name is the SDK's: no sender, the bare line, whatever the room says it is
        listOf(true, false).forEach { isDmRoom ->
            assertThat(formatter.format(move(null), isDmRoom = isDmRoom).toString()).isEqualTo(line)
        }
    }

    // The room-list vectors' answers as Rust's output: the app draws each line exactly as the SDK gave it, and a case Rust answers with
    // no line is Element's own row
    @Test
    fun `every room-list vector's line is drawn as the SDK gives it, and one with no line is Element's`() {
        val bytes = File(ROOM_LIST_VECTORS).readBytes()
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(ROOM_LIST_VECTORS_SHA256)
        val cases = JSONObject(bytes.decodeToString()).getJSONArray("cases")
        assertThat(cases.length()).isEqualTo(58)
        val formatter = createFormatter()
        val element = createDefaultFormatter()
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val line = if (case.isNull("expect")) null else case.getString("expect")
            val event = aRemoteLatestEvent(
                senderId = bob,
                senderProfile = aProfileDetails("Bob"),
                content = UnknownContent,
                spiralMoveLine = line?.let { SpiralMoveLine(it, sender = null) },
            )
            listOf(true, false).forEach { isDmRoom ->
                val drawn = formatter.format(event, isDmRoom = isDmRoom)?.toString()
                val wanted = line ?: element.format(event, isDmRoom = isDmRoom)?.toString()
                assertWithMessage("${case.getString("name")}, a DM: $isDmRoom").that(drawn).isEqualTo(wanted)
            }
        }
    }

    @Test
    fun `an unknown event the SDK has no move line for is Element's line`() {
        val event = aRemoteLatestEvent(senderId = bob, senderProfile = aProfileDetails("Bob"), content = UnknownContent)
        assertThat(createFormatter().format(event, isDmRoom = false)?.toString())
            .isEqualTo(createDefaultFormatter().format(event, isDmRoom = false)?.toString())
    }

    private val toolsState = StateContent(stateKey = "@assistant-bob:domain", content = OtherState.Custom("com.spiral.tools"))

    private fun aMessage(type: MessageType) = MessageContent(body = "", inReplyTo = null, isEdited = false, threadInfo = null, type = type)

    private fun anUndecryptable(data: UnableToDecryptContent.Data) = UnableToDecryptContent(data = data, threadInfo = null)

    @Test
    fun `a post sent from the catalogue is titled in the reader's language, any other by its own title (I7 § 2_5)`() {
        // P4's answer for a template the kept titles name; none for anything else
        val titles = SpiralTemplateTitles { appId -> "Опитування".takeIf { appId == "tpl-poll" } }
        assertTexts(aMessage(aPost(appId = "tpl-poll")), "Interactive, Опитування", titles)
        assertTexts(aMessage(aPost(appId = "tpl-gone")), "Interactive, Poll", titles)
        assertTexts(aMessage(aPost(appId = "tpl-poll")), "Interactive, Poll", SpiralTemplateTitles.None)
    }

    private fun aPost(appId: String) = InteractivePostMessageType("Where to?", appId, "1", "Poll", "1:1", "matrix", "sha256", aMediaSource())

    private fun assertTexts(content: EventContent, text: String, titles: SpiralTemplateTitles = SpiralTemplateTitles.None) {
        val formatter = createFormatter(titles)
        assertThat(formatter.format(anEvent(content), isDmRoom = true).toString()).isEqualTo(text)
        // The name is isolated, so that its direction turns nothing else
        assertThat(formatter.format(anEvent(content), isDmRoom = false).toString()).isEqualTo("⁨Bob⁩: $text")
        assertThat(formatter.format(anEvent(content, isOwn = true), isDmRoom = false).toString()).isEqualTo("You: $text")
    }

    private fun anEvent(content: EventContent, isOwn: Boolean = false) = aRemoteLatestEvent(
        senderId = if (isOwn) A_USER_ID else bob,
        senderProfile = aProfileDetails("Bob"),
        content = content,
        isOwn = isOwn,
    )

    private val strings get() = AndroidStringProvider((RuntimeEnvironment.getApplication() as Context).resources)

    private fun createDefaultFormatter(titles: SpiralTemplateTitles = SpiralTemplateTitles.None): DefaultRoomLatestEventFormatter {
        val client = FakeMatrixClient()
        return DefaultRoomLatestEventFormatter(
            sp = strings,
            roomMembershipContentFormatter = RoomMembershipContentFormatter(client, strings),
            profileChangeContentFormatter = ProfileChangeContentFormatter(strings),
            stateContentFormatter = StateContentFormatter(strings),
            rtcNotificationContentFormatter = RtcNotificationContentFormatter(client, strings),
            permalinkParser = FakePermalinkParser(),
            sessionId = client.sessionId,
            templateTitles = titles,
        )
    }

    private fun createFormatter(titles: SpiralTemplateTitles = SpiralTemplateTitles.None) =
        SpiralRoomLatestEventFormatter(
            defaultFormatter = createDefaultFormatter(titles),
            sp = strings,
            resources = (RuntimeEnvironment.getApplication() as Context).resources,
        )

    private val bob = UserId("@bob:domain")

    private companion object {
        // The device tests' copy (libraries/matrix/impl androidTest), from the module's directory
        const val CALL_VECTORS = "../../matrix/impl/src/androidTest/assets/vectors/call-outcome.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a (Kotlin SDK 26.12.17-spiral.19); iOS's copy is the same
        const val CALL_VECTORS_SHA256 = "a94a289a818327753357225dcf7cd8a87b34cff0b3ccb8bc203bf642e34a13c7"

        // The device test's copy (libraries/matrix/impl androidTest), from the module's directory
        const val ROOM_LIST_VECTORS = "../../matrix/impl/src/androidTest/assets/vectors/room-list-line-vectors.json"

        // crates/spiral-app-state/tests/data/SHA256 of the SDK at spiral/main 5800b18dd (Kotlin SDK spiral.34)
        const val ROOM_LIST_VECTORS_SHA256 = "d064724dff0cceeeeda933ad7994d22aafdf50639df0eb40fa424fcd2f955573"
    }
}
