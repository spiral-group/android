/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.SpiralCallOutcome
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/**
 * call-outcome.json (1.0.5), the SDK's `crates/spiral-platform/tests/vectors`, agreed with iOS: what a call notification amounts to, through
 * the app's own way to Rust (`RustSpiralCallRules`: the timeline's content back in the SDK's type, the answer mapped back) and the SDK's
 * Kotlin bindings, on a device. The chat's tile and the room list's row draw this answer; the room list's own read
 * (`Room.spiralLatestCall`) is the SDK's scenarios, which agree with these.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallOutcomeVectorsTest {
    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    @Test
    fun rustGivesEveryCaseTheAgreedCall() {
        val cases = vectors.getValue("facts_cases").jsonArray.map { it.jsonObject }
        val rules = RustSpiralCallRules()
        val failures = cases.mapNotNull { case ->
            val facts = case.getValue("facts").jsonObject
            // The ring rang `rings_for_ms` from now: its timestamp is now plus that, less its lifetime
            val ringTs = System.currentTimeMillis() + facts.long("rings_for_ms") - LIFETIME_MS
            val call = rules.callOf(
                sender = UserId(facts.text("sender")),
                ownUserId = UserId(facts.text("own_user_id")),
                isDm = facts.flag("is_dm"),
                ringTsMillis = ringTs,
                sendFailed = facts.flag("send_failed"),
                content = facts.content(),
            )
            val wanted = expected(case.getValue("expect").jsonObject, ringTs)
            if (call == wanted) null else "${case["name"]}: got $call, wanted $wanted"
        }
        assertWithMessage("call outcome").that(failures).isEmpty()
        // The file carries no count of its own. Last, so a new case is compared before a count left behind fails
        assertThat(cases).hasSize(75)
    }

    /** The facts as the timeline maps the SDK's `RtcNotification` (`TimelineEventContentMapper`). */
    private fun JsonObject.content(): CallNotifyContent {
        val outcome = getValue("outcome").jsonObject
        return CallNotifyContent(
            callIntent = if (textOrNull("call_intent") == "audio") CallIntent.AUDIO else CallIntent.VIDEO,
            declinedBy = ids("declined_by"),
            activeMembers = ids("active_members"),
            isJoined = flag("is_joined"),
            callStartTsMillis = null,
            notificationType = textOrNull("notification_type"),
            lifetimeMillis = LIFETIME_MS,
            outcome = SpiralCallOutcome(
                answeredBy = outcome.ids("answered_by"),
                answeredTimestamp = outcome.longOrNull("answered_ts"),
                joinedBy = outcome.ids("joined_by"),
                firstJoinedTimestamp = outcome.longOrNull("first_joined_ts"),
                ownUserJoined = outcome.flag("own_user_joined"),
                endedTimestamp = outcome.longOrNull("ended_ts"),
                agentsAnswer = outcome.flag("agents_answer"),
            ),
        )
    }

    private fun expected(expect: JsonObject, ringTs: Long) = SpiralCall(
        outcome = when (val outcome = expect.text("outcome")) {
            "running" -> SpiralCall.Outcome.Running(
                startedMillis = expect.longOrNull("started_ts"),
                isGroup = expect.flag("is_group"),
                isCallerAlone = expect.flag("caller_alone"),
                isOwnInCall = expect.flag("own_in_call"),
                canJoin = expect.flag("can_join"),
            )
            "ringing" -> SpiralCall.Outcome.Ringing
            "declined" -> SpiralCall.Outcome.Declined(isByMe = expect.flag("by_me"))
            "missed" -> SpiralCall.Outcome.Missed
            "cancelled" -> SpiralCall.Outcome.Cancelled
            "answered" -> SpiralCall.Outcome.Answered(lengthSecs = expect.longOrNull("length_secs"))
            "group" -> SpiralCall.Outcome.Group(lengthSecs = expect.longOrNull("length_secs"), isOwnJoined = expect.flag("own_joined"))
            "group_declined" -> SpiralCall.Outcome.GroupDeclined(isByMe = expect.flag("by_me"))
            "ended" -> SpiralCall.Outcome.Ended
            else -> error("an outcome the vectors don't define: $outcome")
        },
        kind = when (val kind = expect.text("kind")) {
            "voice" -> SpiralCall.Kind.Voice
            "video" -> SpiralCall.Kind.Video
            else -> error("a kind the vectors don't define: $kind")
        },
        direction = when (val direction = expect.text("direction")) {
            "incoming" -> SpiralCall.Direction.Incoming
            "outgoing" -> SpiralCall.Direction.Outgoing
            else -> error("a direction the vectors don't define: $direction")
        },
        isMissed = expect.flag("is_missed"),
        ringsUntilMillis = if (expect.optFlag("rings")) ringTs + LIFETIME_MS else null,
    )

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.textOrNull(key: String) = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

    private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long

    private fun JsonObject.longOrNull(key: String) = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.long

    private fun JsonObject.flag(key: String) = getValue(key).jsonPrimitive.boolean

    private fun JsonObject.optFlag(key: String) = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.boolean ?: false

    private fun JsonObject.ids(key: String) = (getValue(key) as JsonArray).map { UserId(it.jsonPrimitive.content) }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/call-outcome.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from; iOS's copy
        const val VECTORS_SHA256 = "a94a289a818327753357225dcf7cd8a87b34cff0b3ccb8bc203bf642e34a13c7"

        /** The lifetime every vector's notification states. */
        const val LIFETIME_MS = 30_000L
    }
}
