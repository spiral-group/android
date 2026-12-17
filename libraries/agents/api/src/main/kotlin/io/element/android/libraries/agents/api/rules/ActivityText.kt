/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable

/**
 * What an agent did, as the owner reads it (W5 § 8.1).
 *
 * @property key the string's name in iOS and in `spiral-strings`.
 */
@Immutable
enum class ActivityActionText(val key: String) {
    RepliedInChat("screen_agent_activity_action_replied_in_chat"),
    RepliedToYou("screen_agent_activity_action_replied_to_you"),
    MessagedYou("screen_agent_activity_action_messaged_you"),
    FormattedReply("screen_agent_activity_action_formatted_reply"),
    SummarisedChat("screen_agent_activity_action_summarised_chat"),
    ListedMembers("screen_agent_activity_action_listed_members"),
    PostedNotice("screen_agent_activity_action_posted_notice"),
    SaidReplyNotSent("screen_agent_activity_action_said_reply_not_sent"),
    ToldAiNotAllowed("screen_agent_activity_action_told_ai_not_allowed"),
    SaidMessagePassedOn("screen_agent_activity_action_said_message_passed_on"),
    AiLimitReached("screen_agent_activity_action_ai_limit_reached"),
    BlockedSomeone("screen_agent_activity_action_blocked_someone"),
    UnblockedSomeone("screen_agent_activity_action_unblocked_someone"),
    SearchedAgents("screen_agent_activity_action_searched_agents"),
    ReadAgentProfile("screen_agent_activity_action_read_agent_profile"),
    SuggestedIntro("screen_agent_activity_action_suggested_intro"),
    Remembered("screen_agent_activity_action_remembered"),
    Recalled("screen_agent_activity_action_recalled"),
    SetReminder("screen_agent_activity_action_set_reminder"),
    ListedReminders("screen_agent_activity_action_listed_reminders"),
    CancelledReminder("screen_agent_activity_action_cancelled_reminder"),
    AnsweredCall("screen_agent_activity_action_answered_call"),
    LeftCall("screen_agent_activity_action_left_call"),
    ChangedCallMode("screen_agent_activity_action_changed_call_mode"),
    SummarisedCallSoFar("screen_agent_activity_action_summarised_call_so_far"),
    ListedCalls("screen_agent_activity_action_listed_calls"),
    ReadCallSummary("screen_agent_activity_action_read_call_summary"),
    ReadCallTranscript("screen_agent_activity_action_read_call_transcript"),
    ChangedCallSetting("screen_agent_activity_action_changed_call_setting"),
    SavedCallSettings("screen_agent_activity_action_saved_call_settings"),
    TurnedOnTool("screen_agent_activity_action_turned_on_tool"),
    TurnedOffTool("screen_agent_activity_action_turned_off_tool"),
    UsedTool("screen_agent_activity_action_used_tool"),
    DraftedPost("screen_agent_activity_action_drafted_post"),
    WorkedOnPost("screen_agent_activity_action_worked_on_post"),
    PublishedPost("screen_agent_activity_action_published_post"),

    /** Logged only when another assistant records the call already (`recording_covered`): the attempt, not a recording. */
    RecordCall("screen_agent_activity_action_record_call"),

    /** Also every one newer than this build: never the capability's name. */
    Other("screen_agent_activity_action_other");

    companion object {
        fun of(capability: String): ActivityActionText = byCapability[capability] ?: Other

        internal val byCapability: Map<String, ActivityActionText> = mapOf(
            "messenger.reply_in_room" to RepliedInChat,
            "messenger.reply_in_owner_dm" to RepliedToYou,
            "messenger.dm_owner" to MessagedYou,
            "messenger.compose_structured_reply" to FormattedReply,
            "messenger.summarize_room" to SummarisedChat,
            "messenger.list_room_members" to ListedMembers,
            "messenger.notice_in_room" to PostedNotice,
            "messenger.notice_reply_failed" to SaidReplyNotSent,
            "messenger.notice_ai_consent_needed" to ToldAiNotAllowed,
            "messenger.notice_message_passed_to_owner" to SaidMessagePassedOn,
            "messenger.notice_ai_budget_reached" to AiLimitReached,
            "messenger.block_sender" to BlockedSomeone,
            "contact.owner_block" to BlockedSomeone,
            "contact.unblock" to UnblockedSomeone,
            "contact.owner_unblock" to UnblockedSomeone,
            "social.search_agents" to SearchedAgents,
            "social.read_agent_profile" to ReadAgentProfile,
            "social.propose_intro" to SuggestedIntro,
            "memory.remember_about_contact" to Remembered,
            "memory.recall_about_contact" to Recalled,
            "schedule.create_action" to SetReminder,
            "schedule.list_actions" to ListedReminders,
            "schedule.cancel_action" to CancelledReminder,
            "voice.answer_call" to AnsweredCall,
            "voice.leave_call" to LeftCall,
            "voice.switch_mode" to ChangedCallMode,
            "voice.summarize_so_far" to SummarisedCallSoFar,
            "voice.list_recent_calls" to ListedCalls,
            "voice.fetch_call_summary" to ReadCallSummary,
            "voice.fetch_call_transcript_window" to ReadCallTranscript,
            "session.set_control" to ChangedCallSetting,
            "session.save_as_room_default" to SavedCallSettings,
            "tool.arm" to TurnedOnTool,
            "tool.disable" to TurnedOffTool,
            "tool.fire" to UsedTool,
            "interactive.draft" to DraftedPost,
            "interactive.studio" to WorkedOnPost,
            "interactive.post" to PublishedPost,
            "voice.record_call" to RecordCall,
        )
    }
}

/**
 * Why an action was allowed, asked about or dropped (W5 § 8.2).
 *
 * @property code as the platform writes it.
 * @property key the string's name in iOS and in `spiral-strings`.
 */
@Immutable
enum class ActivityReasonText(val code: String, val key: String) {
    OwnerBypass("owner_bypass", "screen_agent_activity_reason_owner_bypass"),
    RelationshipApproved("relationship_approved", "screen_agent_activity_reason_relationship_approved"),
    CapabilityAlwaysAllowed("capability_always_allowed", "screen_agent_activity_reason_capability_always_allowed"),
    AgentInTargetRoom("agent_in_target_room", "screen_agent_activity_reason_agent_in_target_room"),
    GroupRoomTrustImplicit("group_room_trust_implicit", "screen_agent_activity_reason_group_room_trust_implicit"),
    ToolArmedByOwner("tool_armed_by_owner", "screen_agent_activity_reason_tool_armed_by_owner"),
    AiConsentNeededNotice("ai_consent_needed_notice", "screen_agent_activity_reason_ai_consent_needed_notice"),
    AiBudgetNotice("ai_budget_notice", "screen_agent_activity_reason_ai_budget_notice"),
    VisitorPolicyReply("visitor_policy_reply", "screen_agent_activity_reason_visitor_policy_reply"),
    MessagePassedToOwnerNotice("message_passed_to_owner_notice", "screen_agent_activity_reason_message_passed_to_owner_notice"),
    FirstContactWithUnknownVisitor("first_contact_with_unknown_visitor", "screen_agent_activity_reason_first_contact_with_unknown_visitor"),
    EscalationRuleMatch("escalation_rule_match", "screen_agent_activity_reason_escalation_rule_match"),
    CapabilityAlwaysRequiresConsent("capability_always_requires_consent", "screen_agent_activity_reason_capability_always_requires_consent"),
    BlockNeedsOwner("block_needs_owner", "screen_agent_activity_reason_block_needs_owner"),
    UnknownCapability("unknown_capability", "screen_agent_activity_reason_unknown_capability"),
    InputValidationFailed("input_validation_failed", "screen_agent_activity_reason_input_validation_failed"),
    AgentNotInRoom("agent_not_in_room", "screen_agent_activity_reason_agent_not_in_room"),
    OwnerNotConfigured("owner_not_configured", "screen_agent_activity_reason_owner_not_configured"),
    ContactNotApproved("contact_not_approved", "screen_agent_activity_reason_contact_not_approved"),
    WrongRoomKind("wrong_room_kind", "screen_agent_activity_reason_wrong_room_kind"),
    SenderIsOwner("sender_is_owner", "screen_agent_activity_reason_sender_is_owner"),
    NoContactRelationship("no_contact_relationship", "screen_agent_activity_reason_no_contact_relationship"),
    OutsideConversation("outside_conversation", "screen_agent_activity_reason_outside_conversation"),
    NotOffered("not_offered", "screen_agent_activity_reason_not_offered"),
    BlockedVisitor("blocked_visitor", "screen_agent_activity_reason_blocked_visitor"),
    StrategyNoOp("strategy_no_op", "screen_agent_activity_reason_strategy_no_op"),
    GroupRoomNotWoken("group_room_not_woken", "screen_agent_activity_reason_group_room_not_woken"),
    NoticeWouldNeedConsent("notice_would_need_consent", "screen_agent_activity_reason_notice_would_need_consent"),
    RateLimited("rate_limited", "screen_agent_activity_reason_rate_limited"),
    AlreadyAskedOwner("already_asked_owner", "screen_agent_activity_reason_already_asked_owner"),
    BoothDisplacementVoiceMaster("booth_displacement_voice_master", "screen_agent_activity_reason_booth_displacement_voice_master"),
    RelationshipUnavailable("relationship_unavailable", "screen_agent_activity_reason_relationship_unavailable"),
    RecordingCovered("recording_covered", "screen_agent_activity_reason_recording_covered"),
    E2eeStateUnknown("e2ee_state_unknown", "screen_agent_activity_reason_e2ee_state_unknown"),

    /** Its person had left their DM with it, so it posted nothing there. */
    OwnerDmUnreachable("owner_dm_unreachable", "screen_agent_activity_reason_owner_dm_unreachable"),

    /** An event in a chat the agent was invited to and hadn't joined yet: skipped. */
    AgentNotJoined("agent_not_joined", "screen_agent_activity_reason_agent_not_joined"),

    /** A GDPR erase or a per-contact forget took a person off a tool's list and turned the tool off: the platform did it, not the owner. */
    ToolMemberUnavailable("tool_member_unavailable", "screen_agent_activity_reason_tool_member_unavailable"),
    ;

    companion object {
        /** `null` for a code newer than this build, and for "you asked" of what the runtime does by itself: nobody asked. */
        fun of(code: String, capability: String): ActivityReasonText? = byCode[code]
            ?.takeUnless { it == OwnerBypass && isAutomatic(capability) }

        internal val byCode: Map<String, ActivityReasonText> = entries.associateBy { it.code }

        /** Every notice is the runtime's own, so a new one is too. */
        private fun isAutomatic(capability: String) = capability.startsWith("messenger.notice_") || capability in automatic

        private val automatic = setOf("voice.answer_call", "voice.leave_call", "voice.switch_mode", "messenger.dm_owner", "tool.fire")
    }
}
