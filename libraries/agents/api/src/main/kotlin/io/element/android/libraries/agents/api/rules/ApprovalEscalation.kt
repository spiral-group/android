/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable

/** @property key the string's name in iOS and in `spiral-strings`. */
@Immutable
enum class ApprovalCardText(val key: String) {
    FirstContact("screen_approval_detail_escalation_first_contact"),
    ColdOutreach("screen_approval_detail_escalation_cold_outreach"),
    EveryReply("screen_approval_detail_escalation_every_reply"),

    /** Takes the words. */
    Keywords("screen_approval_detail_escalation_keywords"),
    RuleMatch("screen_approval_detail_escalation_rule_match"),
    BlockSender("screen_approval_detail_escalation_block_sender"),
    Unknown("screen_approval_detail_escalation_unknown"),
}

/** @property key the string's name in iOS and in `spiral-strings`. */
@Immutable
enum class ApprovalPushText(val key: String) {
    FirstContact("notification_approval_body_first_contact"),
    ColdOutreach("notification_approval_body_cold_outreach"),
    RuleMatch("notification_approval_body_rule_match"),
    BlockSender("notification_approval_body_block_sender"),
    Other("notification_approval_body"),
}

/** Why a card asks the owner (W5 § 5.2): one reading of the platform's tag for the card and the push. */
@Immutable
sealed interface ApprovalEscalation {
    val cardText: ApprovalCardText
    val pushText: ApprovalPushText

    /** Someone wrote to the owner's agent for the first time. */
    data object FirstContact : ApprovalEscalation {
        override val cardText = ApprovalCardText.FirstContact
        override val pushText = ApprovalPushText.FirstContact
    }

    /** The agent wants to write to someone first. */
    data object ColdOutreach : ApprovalEscalation {
        override val cardText = ApprovalCardText.ColdOutreach
        override val pushText = ApprovalPushText.ColdOutreach
    }

    /** The agent's rules ask about every reply. */
    data object EveryReply : ApprovalEscalation {
        override val cardText = ApprovalCardText.EveryReply
        override val pushText = ApprovalPushText.RuleMatch
    }

    /** The message has words a rule watches for. */
    data class Keywords(val words: String) : ApprovalEscalation {
        override val cardText = ApprovalCardText.Keywords
        override val pushText = ApprovalPushText.RuleMatch
    }

    data object RuleMatch : ApprovalEscalation {
        override val cardText = ApprovalCardText.RuleMatch
        override val pushText = ApprovalPushText.RuleMatch
    }

    /** The agent asks to block whom it was answering. */
    data object BlockSender : ApprovalEscalation {
        override val cardText = ApprovalCardText.BlockSender
        override val pushText = ApprovalPushText.BlockSender
    }

    /** Newer than this build. */
    data object Unknown : ApprovalEscalation {
        override val cardText = ApprovalCardText.Unknown
        override val pushText = ApprovalPushText.Other
    }

    companion object {
        /**
         * @param reason the platform's `escalation_reason`.
         * @param contextKind the card's `kind`, asked only when the reason is missing or newer than this build; a push has none.
         * @param hasVisitor whether the card names a visitor: a first contact has no kind.
         */
        fun of(reason: String?, contextKind: String?, hasVisitor: Boolean): ApprovalEscalation = when {
            reason == "personal_agent_first_contact" -> FirstContact
            reason == "cold_outreach_first_contact" -> ColdOutreach
            reason == "always" -> EveryReply
            reason == "escalation_rule_match" || reason == "any_of" || reason == "all_of" -> RuleMatch
            reason == ApprovalContext.BLOCK_SENDER -> BlockSender
            reason != null && reason.startsWith(KEYWORDS_PREFIX) && reason.endsWith(")") -> {
                val words = reason.removePrefix(KEYWORDS_PREFIX).removeSuffix(")").trim()
                if (words.isEmpty()) RuleMatch else Keywords(words)
            }
            contextKind == ApprovalContext.COLD_OUTREACH -> ColdOutreach
            contextKind == ApprovalContext.BLOCK_SENDER -> BlockSender
            contextKind == null && hasVisitor -> FirstContact
            else -> Unknown
        }

        private const val KEYWORDS_PREFIX = "message_contains("
    }
}
