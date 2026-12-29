/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import io.element.android.libraries.spiralrules.push.SpiralOneLine
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

/**
 * What a `com.spiral.notice` message says (W3 § 10.1). The server knows what happened and the device the reader's language, so it carries
 * facts and the words are chosen where it is drawn.
 */
sealed interface SpiralNotice {
    /**
     * Whether the phone notifies of it (the operator, 2026-12-27; iOS's `SpiralNotice.Kind.notifies` is the same list): somebody's words
     * passed on, and a change to the account that its owner may not have made. The rest answers what the person just did, or can wait in
     * the chat.
     */
    val notifies: Boolean
        get() = when (this) {
            is RelayedToOwner, is PhraseChanged, AppleLinked, GoogleLinked, PhoneNumberMoved -> true
            is ReferralJoined, is Welcome, ReplyFailed, ActionDoneReplyFailed, ReplyWithheld, is AiBudgetReached, is AiCategoryPaused,
            is MessagePassedToOwner, is IntroSuggestion, is SummaryMovedToDm, is RecordingMovedToDm, is AiConsentNeeded -> false
        }

    /** The name is as the server saw it then. */
    data class ReferralJoined(val joinedUserId: String, val joinedDisplayName: String?) : SpiralNotice

    data class Welcome(val ownerDisplayName: String, val agentDisplayName: String, val behavior: String?) : SpiralNotice {
        /** The reader's own assistant's welcome, the one that offers starters. */
        val isPersonalAssistant: Boolean get() = behavior == "personal_assistant"

        /** For "Hi, Anna!". */
        val ownerFirstName: String get() = ownerDisplayName.trim().takeWhile { !it.isWhitespace() }
    }

    data class PhraseChanged(val deviceName: String?) : SpiralNotice

    /** It names no device, even if one is sent: a stolen token would name the owner's own phone and look reassuring. */
    data object AppleLinked : SpiralNotice

    /** As [AppleLinked]: it names no device, even if one is sent. */
    data object GoogleLinked : SpiralNotice

    /** The number was confirmed on another account and left this one (ADR-0100). It names no number and nobody, even if they are sent. */
    data object PhoneNumberMoved : SpiralNotice

    data object ReplyFailed : SpiralNotice

    /** The agent made the change it was asked for, then its reply failed: sending again would make the change twice (1.0.5, DECISIONS 2026-12-19). */
    data object ActionDoneReplyFailed : SpiralNotice

    data object ReplyWithheld : SpiralNotice

    data class AiBudgetReached(val resetsAt: Instant) : SpiralNotice

    /** With no time to end at, the pause is until someone changes it. */
    data class AiCategoryPaused(val category: AiCategory, val pauseUntil: Instant?) : SpiralNotice

    data class MessagePassedToOwner(val ownerDisplayName: String, val greeting: String?) : SpiralNotice

    data class IntroSuggestion(val candidateAgentId: String, val summary: String, val suggestedOpener: String) : SpiralNotice

    data class SummaryMovedToDm(val roomId: String) : SpiralNotice

    data class RecordingMovedToDm(val roomId: String) : SpiralNotice

    /** [fromDisplayName] is the asker's name as the server knew it then, on one line ([SpiralOneLine.name]); null when it gave none. */
    data class RelayedToOwner(val note: String, val fromUserId: String, val roomId: String, val fromDisplayName: String? = null) : SpiralNotice

    data class AiConsentNeeded(val agentDisplayName: String) : SpiralNotice

    enum class AiCategory(val wireName: String) {
        Messages("messages"),
        RoomTools("room_tools"),
        Posts("posts"),
        Calls("calls"),
        CallTranslation("call_translation"),
        CallSummaries("call_summaries"),
        Other("other");

        companion object {
            /** One newer than this build reads as other. */
            fun fromWire(wireName: String): AiCategory = entries.firstOrNull { it.wireName == wireName } ?: Other
        }
    }

    companion object {
        const val MSGTYPE = "com.spiral.notice"

        /**
         * Null when it isn't a notice this build can draw: the message is then its `body`. A [CallSummary] isn't one either.
         *
         * @param data the message's extra keys, as JSON.
         */
        fun parse(data: String): SpiralNotice? = noticeFacts(data)?.let { of(it.string("kind"), it) }

        private fun of(kind: String?, facts: JsonObject): SpiralNotice? = when (kind) {
            "referral_joined" -> facts.id("joined_user_id", '@')?.let { ReferralJoined(it, facts.text("joined_display_name")) }
            "welcome" -> welcome(facts)
            "phrase_changed" -> PhraseChanged(facts.text("device_name"))
            "apple_linked" -> AppleLinked
            "google_linked" -> GoogleLinked
            "phone_number_moved" -> PhoneNumberMoved
            "reply_failed" -> ReplyFailed
            "action_done_reply_failed" -> ActionDoneReplyFailed
            "reply_withheld" -> ReplyWithheld
            "ai_budget_reached" -> facts.string("resets_at")?.let(::instantOrNull)?.let(::AiBudgetReached)
            "ai_category_paused" -> aiCategoryPaused(facts)
            "message_passed_to_owner" -> facts.text("owner_display_name")?.let { MessagePassedToOwner(it, facts.text("greeting")) }
            "intro_suggestion" -> introSuggestion(facts)
            "summary_moved_to_dm" -> facts.id("room_id", '!')?.let(::SummaryMovedToDm)
            "recording_moved_to_dm" -> facts.id("room_id", '!')?.let(::RecordingMovedToDm)
            "relayed_to_owner" -> relayedToOwner(facts)
            "ai_consent_needed" -> facts.text("agent_display_name")?.let(::AiConsentNeeded)
            else -> null
        }

        private fun welcome(facts: JsonObject): Welcome? {
            val owner = facts.string("owner_display_name")?.takeIf { it.isNotEmpty() } ?: return null
            val agent = facts.string("agent_display_name")?.takeIf { it.isNotEmpty() } ?: return null
            return Welcome(owner, agent, facts.string("behavior"))
        }

        private fun aiCategoryPaused(facts: JsonObject): AiCategoryPaused? {
            val category = AiCategory.fromWire(facts.string("category") ?: return null)
            val pauseUntil = facts["pause_until"]
            if (pauseUntil == null || pauseUntil is JsonNull) return AiCategoryPaused(category, pauseUntil = null)
            return pauseUntil.stringOrNull?.let(::instantOrNull)?.let { AiCategoryPaused(category, it) }
        }

        private fun introSuggestion(facts: JsonObject): IntroSuggestion? {
            val candidate = facts.id("candidate_agent_mxid", '@') ?: return null
            val summary = facts.text("summary") ?: return null
            return facts.text("suggested_opener")?.let { IntroSuggestion(candidate, summary, it) }
        }

        private fun relayedToOwner(facts: JsonObject): RelayedToOwner? {
            val note = facts.text("note") ?: return null
            val fromUserId = facts.id("from_user_id", '@') ?: return null
            return facts.id("room_id", '!')?.let { RelayedToOwner(note, fromUserId, it, facts.string("from_display_name")?.let(SpiralOneLine::name)) }
        }

        private fun instantOrNull(text: String): Instant? = try {
            OffsetDateTime.parse(text).toInstant()
        } catch (_: DateTimeException) {
            null
        }
    }
}

internal fun noticeFacts(data: String): JsonObject? = parseJsonObject(data)?.get(SpiralNotice.MSGTYPE) as? JsonObject
