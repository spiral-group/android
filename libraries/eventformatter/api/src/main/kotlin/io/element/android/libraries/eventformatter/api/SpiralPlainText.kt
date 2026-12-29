/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.api

import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.SpiralLatestEventRow
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.CallSummary
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.spiralrules.push.SpiralOneLine
import java.util.Locale

/**
 * Spiral's messages in one line, the same in the timeline's quotes, the room list, the pinned banner and a push (W3 §§ 2.1, 10.2): a
 * notice by its title (the referral's sentence, the relayed note), a post by its kind and title and never its text, a draft by its title.
 */
object SpiralPlainText {
    /** The texts, from whatever the caller reads strings with. */
    fun interface Words {
        fun get(id: Int, vararg args: Any): String
    }

    private const val GENERATING_MSGTYPE = "com.spiral.app.generating"

    /**
     * Null when [type] isn't one of Spiral's, or reads as its body anyway: the caller's own words apply. A notice is worded only from an
     * agent of the reader's server (AD66); anyone else's, another server's agent's included, is its body.
     *
     * @param type the message's type.
     * @param sender who sent it.
     * @param ownUserId the reader; null where it isn't known, which words no notice.
     * @param titles the catalogue's, for a post sent from it.
     * @param words the strings, from whatever the caller reads them with.
     */
    fun of(type: MessageType, sender: UserId, ownUserId: UserId?, titles: SpiralTemplateTitles, words: Words): String? = when (type) {
        is OtherMessageType -> when {
            type.msgType == SpiralNotice.MSGTYPE && ownUserId != null && SpiralAgentId.isLocalAgent(sender.value, ownUserId.value) ->
                noticeLine(type)?.let { it(words) }
            type.msgType == GENERATING_MSGTYPE -> type.body
            else -> null
        }
        is InteractivePostMessageType -> words.get(SpiralStrings.a11y_spiral_app_post, postTitle(type, titles))
        is InteractiveDraftMessageType -> type.title
        else -> null
    }

    /** A post's title: a catalogue template's in the reader's language (I7 § 2.5), else the one it was sent with. */
    fun postTitle(type: InteractivePostMessageType, titles: SpiralTemplateTitles): String = titles.title(type.appId) ?: type.title

    /**
     * A push's words for a message type the SDK doesn't know (W1 § 3, as iOS's notification extension): a call summary, of any sender, is
     * its body (decision 371); a notice that notifies ([SpiralNotice.notifies]) is its card's title, only from an agent of the reader's
     * server, since anybody can send the type; anything else shows nothing (`null`).
     *
     * A relayed note is one line after who it is from, «From Olena: …»: alone, or on a line of its own, it could read just like a security
     * card. Their name chose its words too: it is isolated, and without one it is their ID.
     *
     * @param type the message's type.
     * @param sender who sent it.
     * @param ownUserId the reader.
     * @param words the strings, from whatever the caller reads them with.
     */
    fun push(type: OtherMessageType, sender: UserId, ownUserId: UserId, words: Words): String? {
        if (type.msgType != SpiralNotice.MSGTYPE) return null
        if (CallSummary.parse(type.data) != null) return type.body
        val notice = SpiralNotice.parse(type.data)
            ?.takeIf { it.notifies && SpiralAgentId.isLocalAgent(sender.value, ownUserId.value) }
            ?: return null
        if (notice !is SpiralNotice.RelayedToOwner) return title(notice, isFromMe = false, relayedSenderName = null, words = words)
        // The ID left to right (LRI), the name in its own direction (FSI), each closed by a PDI
        val name = notice.fromDisplayName?.let { "\u2068$it\u2069" } ?: "\u2066${SpiralOneLine.name(notice.fromUserId)}\u2069"
        val title = title(notice, isFromMe = notice.fromUserId == ownUserId.value, relayedSenderName = name, words = words)
        return words.get(SpiralStrings.screen_feed_activity_quote, title, SpiralOneLine.of(notice.note))
    }

    private fun noticeLine(type: OtherMessageType): ((Words) -> String)? {
        if (CallSummary.parse(type.data) != null) return { type.body }
        val notice = SpiralNotice.parse(type.data) ?: return null
        return { words -> notice(notice, words) }
    }

    /** The title; but the referral's sentence and the relayed note. */
    fun notice(notice: SpiralNotice, words: Words): String = when (notice) {
        is SpiralNotice.ReferralJoined -> words.get(SpiralStrings.notice_referral_joined, notice.joinedDisplayName ?: notice.joinedUserId)
        is SpiralNotice.RelayedToOwner -> notice.note
        else -> title(notice, isFromMe = false, relayedSenderName = null, words = words)
    }

    /** A notice card's title. [isFromMe]: a relayed note the reader wrote; [relayedSenderName] the writer's name here, if known. */
    fun title(notice: SpiralNotice, isFromMe: Boolean, relayedSenderName: String?, words: Words): String = when (notice) {
        is SpiralNotice.ReferralJoined -> words.get(SpiralStrings.notice_referral_joined_title)
        is SpiralNotice.Welcome -> words.get(SpiralStrings.notice_welcome_title, notice.ownerFirstName)
        is SpiralNotice.PhraseChanged -> words.get(SpiralStrings.notice_phrase_changed_title)
        SpiralNotice.AppleLinked -> words.get(SpiralStrings.notice_apple_linked_title)
        SpiralNotice.GoogleLinked -> words.get(SpiralStrings.notice_google_linked_title)
        SpiralNotice.PhoneNumberMoved -> words.get(SpiralStrings.notice_phone_number_moved_title)
        SpiralNotice.ReplyFailed -> words.get(SpiralStrings.notice_reply_failed_title)
        SpiralNotice.ActionDoneReplyFailed -> words.get(SpiralStrings.notice_action_done_reply_failed_title)
        SpiralNotice.ReplyWithheld -> words.get(SpiralStrings.notice_reply_withheld_title)
        is SpiralNotice.AiBudgetReached -> words.get(SpiralStrings.notice_ai_budget_reached_title)
        // Until W5 brings the pause line with its date, the category alone
        is SpiralNotice.AiCategoryPaused -> words.get(SpiralStrings.screen_agent_usage_category_paused, categoryName(notice.category, words))
        is SpiralNotice.MessagePassedToOwner -> words.get(SpiralStrings.notice_message_passed_title)
        is SpiralNotice.IntroSuggestion -> words.get(SpiralStrings.notice_intro_suggestion_title)
        is SpiralNotice.SummaryMovedToDm -> words.get(SpiralStrings.notice_summary_moved_title)
        is SpiralNotice.RecordingMovedToDm -> words.get(SpiralStrings.notice_recording_moved_title)
        is SpiralNotice.RelayedToOwner -> if (isFromMe) {
            words.get(SpiralStrings.notice_relayed_to_owner_title_you)
        } else {
            words.get(SpiralStrings.notice_relayed_to_owner_title, relayedSenderName ?: notice.fromUserId)
        }
        is SpiralNotice.AiConsentNeeded -> words.get(SpiralStrings.notice_ai_consent_needed_title)
    }

    private fun categoryName(category: SpiralNotice.AiCategory, words: Words): String = words.get(
        when (category) {
            SpiralNotice.AiCategory.Messages -> SpiralStrings.screen_agent_usage_category_messages
            SpiralNotice.AiCategory.RoomTools -> SpiralStrings.screen_agent_usage_category_room_tools
            SpiralNotice.AiCategory.Posts -> SpiralStrings.screen_agent_usage_category_posts
            SpiralNotice.AiCategory.Calls -> SpiralStrings.screen_agent_usage_category_calls
            SpiralNotice.AiCategory.CallTranslation -> SpiralStrings.screen_agent_usage_category_call_translation
            SpiralNotice.AiCategory.CallSummaries -> SpiralStrings.screen_agent_usage_category_call_summaries
            SpiralNotice.AiCategory.Other -> SpiralStrings.screen_agent_usage_category_other
        }
    )

    /**
     * The room list's line for its latest event's [row]: the timeline's words for it, complete and naming its actor, so the caller adds no
     * sender prefix. [agentName] is the sender's name, as the timeline names it. Null for a row this build doesn't word.
     */
    fun latestRow(row: SpiralLatestEventRow, agentName: String, locale: Locale, words: Words): String? = when (row) {
        is ToolsRow -> row.lines.joinToString(separator = "\n") { toolLine(it, agentName, locale, words) }
        else -> null
    }

    /** One line of a tools row (W3 § 11); [agentName] where it isn't the reader's own doing. */
    fun toolLine(line: ToolsRowLine, agentName: String, locale: Locale, words: Words): String = when (line) {
        is ToolsRowLine.TurnedOn -> if (line.isByYou) {
            words.get(SpiralStrings.state_event_spiral_tool_on_by_you, toolName(line.tool, locale, words))
        } else {
            words.get(SpiralStrings.state_event_spiral_tool_on, agentName, toolName(line.tool, locale, words))
        }
        is ToolsRowLine.TurnedOff -> if (line.isByYou) {
            words.get(SpiralStrings.state_event_spiral_tool_off_by_you, toolName(line.tool, locale, words))
        } else {
            words.get(SpiralStrings.state_event_spiral_tool_off, agentName, toolName(line.tool, locale, words))
        }
        is ToolsRowLine.TurnedOffBySystem -> words.get(SpiralStrings.state_event_spiral_tool_off_by_system, toolName(line.tool, locale, words), agentName)
        is ToolsRowLine.LanguageChanged -> if (line.isByYou) {
            words.get(SpiralStrings.state_event_spiral_tool_language_changed_by_you, languageName(line.from, locale), languageName(line.to, locale))
        } else {
            words.get(SpiralStrings.state_event_spiral_tool_language_changed, agentName, languageName(line.from, locale), languageName(line.to, locale))
        }
        is ToolsRowLine.Changed -> if (line.isByYou) {
            words.get(SpiralStrings.state_event_spiral_tool_changed_by_you, toolName(line.tool, locale, words))
        } else {
            words.get(SpiralStrings.state_event_spiral_tool_changed, agentName, toolName(line.tool, locale, words))
        }
        is ToolsRowLine.Snapshot -> if (line.tools.isEmpty()) {
            words.get(SpiralStrings.state_event_spiral_tools_off, agentName)
        } else {
            val separator = words.get(SpiralStrings.common_call_length_separator)
            words.get(SpiralStrings.state_event_spiral_tools_active, agentName, line.tools.joinToString(separator) { toolName(it, locale, words) })
        }
        ToolsRowLine.Updated -> words.get(SpiralStrings.state_event_spiral_tools_updated, agentName)
    }

    /** Translate with its language, else the kind's name (W3 § 11). */
    fun toolName(tool: ToolLabel, locale: Locale, words: Words): String {
        // The SDK's labels carry a language only for a kind that takes one
        tool.language?.let { return words.get(SpiralStrings.screen_agent_tools_list_title_translate, languageName(it, locale)) }
        return words.get(
            when (tool.kind) {
                RoomToolKind.Translate, RoomToolKind.LiveTranslate -> SpiralStrings.screen_arm_tool_kind_translate
                RoomToolKind.Simplify -> SpiralStrings.screen_arm_tool_kind_simplify
                RoomToolKind.Correct -> SpiralStrings.screen_arm_tool_kind_correct
                RoomToolKind.Rephrase -> SpiralStrings.screen_arm_tool_kind_rephrase
                RoomToolKind.Summarize -> SpiralStrings.screen_arm_tool_kind_summarize
                RoomToolKind.Custom -> SpiralStrings.screen_arm_tool_kind_custom
                RoomToolKind.CallSummary -> SpiralStrings.screen_agent_capabilities_call_summary_title
                RoomToolKind.CallRecording -> SpiralStrings.screen_agent_capabilities_call_recording_title
                null -> SpiralStrings.screen_agent_tools_list_title_unknown
            }
        )
    }

    /** «Ukrainian», in [locale] and capitalised; the code itself when the system has no name for it. */
    fun languageName(code: String, locale: Locale): String {
        val name = Locale.forLanguageTag(code).getDisplayLanguage(locale).takeIf { it.isNotBlank() } ?: code
        return name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
}
