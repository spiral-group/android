/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.annotation.StringRes
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.rules.ActivityActionText
import io.element.android.libraries.agents.api.rules.ActivityReasonText
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalCardText
import io.element.android.libraries.spiral.strings.SpiralStrings

// The rules name iOS's keys; these are the words. A test checks each resource's name against its key, so none reads a neighbour's.

@StringRes
internal fun ActivityActionText.res(): Int = when (this) {
    ActivityActionText.RepliedInChat -> SpiralStrings.screen_agent_activity_action_replied_in_chat
    ActivityActionText.RepliedToYou -> SpiralStrings.screen_agent_activity_action_replied_to_you
    ActivityActionText.MessagedYou -> SpiralStrings.screen_agent_activity_action_messaged_you
    ActivityActionText.FormattedReply -> SpiralStrings.screen_agent_activity_action_formatted_reply
    ActivityActionText.SummarisedChat -> SpiralStrings.screen_agent_activity_action_summarised_chat
    ActivityActionText.ListedMembers -> SpiralStrings.screen_agent_activity_action_listed_members
    ActivityActionText.PostedNotice -> SpiralStrings.screen_agent_activity_action_posted_notice
    ActivityActionText.SaidReplyNotSent -> SpiralStrings.screen_agent_activity_action_said_reply_not_sent
    ActivityActionText.ToldAiNotAllowed -> SpiralStrings.screen_agent_activity_action_told_ai_not_allowed
    ActivityActionText.SaidMessagePassedOn -> SpiralStrings.screen_agent_activity_action_said_message_passed_on
    ActivityActionText.AiLimitReached -> SpiralStrings.screen_agent_activity_action_ai_limit_reached
    ActivityActionText.BlockedSomeone -> SpiralStrings.screen_agent_activity_action_blocked_someone
    ActivityActionText.UnblockedSomeone -> SpiralStrings.screen_agent_activity_action_unblocked_someone
    ActivityActionText.SearchedAgents -> SpiralStrings.screen_agent_activity_action_searched_agents
    ActivityActionText.ReadAgentProfile -> SpiralStrings.screen_agent_activity_action_read_agent_profile
    ActivityActionText.SuggestedIntro -> SpiralStrings.screen_agent_activity_action_suggested_intro
    ActivityActionText.Remembered -> SpiralStrings.screen_agent_activity_action_remembered
    ActivityActionText.Recalled -> SpiralStrings.screen_agent_activity_action_recalled
    ActivityActionText.SetReminder -> SpiralStrings.screen_agent_activity_action_set_reminder
    ActivityActionText.ListedReminders -> SpiralStrings.screen_agent_activity_action_listed_reminders
    ActivityActionText.CancelledReminder -> SpiralStrings.screen_agent_activity_action_cancelled_reminder
    ActivityActionText.AnsweredCall -> SpiralStrings.screen_agent_activity_action_answered_call
    ActivityActionText.LeftCall -> SpiralStrings.screen_agent_activity_action_left_call
    ActivityActionText.ChangedCallMode -> SpiralStrings.screen_agent_activity_action_changed_call_mode
    ActivityActionText.SummarisedCallSoFar -> SpiralStrings.screen_agent_activity_action_summarised_call_so_far
    ActivityActionText.ListedCalls -> SpiralStrings.screen_agent_activity_action_listed_calls
    ActivityActionText.ReadCallSummary -> SpiralStrings.screen_agent_activity_action_read_call_summary
    ActivityActionText.ReadCallTranscript -> SpiralStrings.screen_agent_activity_action_read_call_transcript
    ActivityActionText.ChangedCallSetting -> SpiralStrings.screen_agent_activity_action_changed_call_setting
    ActivityActionText.SavedCallSettings -> SpiralStrings.screen_agent_activity_action_saved_call_settings
    ActivityActionText.TurnedOnTool -> SpiralStrings.screen_agent_activity_action_turned_on_tool
    ActivityActionText.TurnedOffTool -> SpiralStrings.screen_agent_activity_action_turned_off_tool
    ActivityActionText.UsedTool -> SpiralStrings.screen_agent_activity_action_used_tool
    ActivityActionText.DraftedPost -> SpiralStrings.screen_agent_activity_action_drafted_post
    ActivityActionText.WorkedOnPost -> SpiralStrings.screen_agent_activity_action_worked_on_post
    ActivityActionText.PublishedPost -> SpiralStrings.screen_agent_activity_action_published_post
    ActivityActionText.RecordCall -> SpiralStrings.screen_agent_activity_action_record_call
    ActivityActionText.Other -> SpiralStrings.screen_agent_activity_action_other
}

@StringRes
internal fun ActivityReasonText.res(): Int = when (this) {
    ActivityReasonText.OwnerBypass -> SpiralStrings.screen_agent_activity_reason_owner_bypass
    ActivityReasonText.RelationshipApproved -> SpiralStrings.screen_agent_activity_reason_relationship_approved
    ActivityReasonText.CapabilityAlwaysAllowed -> SpiralStrings.screen_agent_activity_reason_capability_always_allowed
    ActivityReasonText.AgentInTargetRoom -> SpiralStrings.screen_agent_activity_reason_agent_in_target_room
    ActivityReasonText.GroupRoomTrustImplicit -> SpiralStrings.screen_agent_activity_reason_group_room_trust_implicit
    ActivityReasonText.ToolArmedByOwner -> SpiralStrings.screen_agent_activity_reason_tool_armed_by_owner
    ActivityReasonText.AiConsentNeededNotice -> SpiralStrings.screen_agent_activity_reason_ai_consent_needed_notice
    ActivityReasonText.AiBudgetNotice -> SpiralStrings.screen_agent_activity_reason_ai_budget_notice
    ActivityReasonText.VisitorPolicyReply -> SpiralStrings.screen_agent_activity_reason_visitor_policy_reply
    ActivityReasonText.MessagePassedToOwnerNotice -> SpiralStrings.screen_agent_activity_reason_message_passed_to_owner_notice
    ActivityReasonText.FirstContactWithUnknownVisitor -> SpiralStrings.screen_agent_activity_reason_first_contact_with_unknown_visitor
    ActivityReasonText.EscalationRuleMatch -> SpiralStrings.screen_agent_activity_reason_escalation_rule_match
    ActivityReasonText.CapabilityAlwaysRequiresConsent -> SpiralStrings.screen_agent_activity_reason_capability_always_requires_consent
    ActivityReasonText.BlockNeedsOwner -> SpiralStrings.screen_agent_activity_reason_block_needs_owner
    ActivityReasonText.UnknownCapability -> SpiralStrings.screen_agent_activity_reason_unknown_capability
    ActivityReasonText.InputValidationFailed -> SpiralStrings.screen_agent_activity_reason_input_validation_failed
    ActivityReasonText.AgentNotInRoom -> SpiralStrings.screen_agent_activity_reason_agent_not_in_room
    ActivityReasonText.OwnerNotConfigured -> SpiralStrings.screen_agent_activity_reason_owner_not_configured
    ActivityReasonText.ContactNotApproved -> SpiralStrings.screen_agent_activity_reason_contact_not_approved
    ActivityReasonText.WrongRoomKind -> SpiralStrings.screen_agent_activity_reason_wrong_room_kind
    ActivityReasonText.SenderIsOwner -> SpiralStrings.screen_agent_activity_reason_sender_is_owner
    ActivityReasonText.NoContactRelationship -> SpiralStrings.screen_agent_activity_reason_no_contact_relationship
    ActivityReasonText.OutsideConversation -> SpiralStrings.screen_agent_activity_reason_outside_conversation
    ActivityReasonText.NotOffered -> SpiralStrings.screen_agent_activity_reason_not_offered
    ActivityReasonText.BlockedVisitor -> SpiralStrings.screen_agent_activity_reason_blocked_visitor
    ActivityReasonText.StrategyNoOp -> SpiralStrings.screen_agent_activity_reason_strategy_no_op
    ActivityReasonText.GroupRoomNotWoken -> SpiralStrings.screen_agent_activity_reason_group_room_not_woken
    ActivityReasonText.NoticeWouldNeedConsent -> SpiralStrings.screen_agent_activity_reason_notice_would_need_consent
    ActivityReasonText.RateLimited -> SpiralStrings.screen_agent_activity_reason_rate_limited
    ActivityReasonText.AlreadyAskedOwner -> SpiralStrings.screen_agent_activity_reason_already_asked_owner
    ActivityReasonText.BoothDisplacementVoiceMaster -> SpiralStrings.screen_agent_activity_reason_booth_displacement_voice_master
    ActivityReasonText.RelationshipUnavailable -> SpiralStrings.screen_agent_activity_reason_relationship_unavailable
    ActivityReasonText.RecordingCovered -> SpiralStrings.screen_agent_activity_reason_recording_covered
    ActivityReasonText.E2eeStateUnknown -> SpiralStrings.screen_agent_activity_reason_e2ee_state_unknown
    ActivityReasonText.OwnerDmUnreachable -> SpiralStrings.screen_agent_activity_reason_owner_dm_unreachable
    ActivityReasonText.AgentNotJoined -> SpiralStrings.screen_agent_activity_reason_agent_not_joined
    ActivityReasonText.ToolMemberUnavailable -> SpiralStrings.screen_agent_activity_reason_tool_member_unavailable
}

/** The word at the end of an activity row. */
@StringRes
internal fun ActivityOutcome.res(): Int = when (this) {
    ActivityOutcome.Pending -> SpiralStrings.screen_agent_activity_filter_pending_consent
    ActivityOutcome.Executed -> SpiralStrings.screen_agent_activity_filter_executed
    ActivityOutcome.Failed -> SpiralStrings.screen_agent_activity_filter_failed
    ActivityOutcome.Declined -> SpiralStrings.screen_agent_activity_filter_declined
    ActivityOutcome.Cancelled -> SpiralStrings.screen_agent_activity_filter_cancelled
    ActivityOutcome.Denied -> SpiralStrings.screen_agent_activity_filter_denied
    ActivityOutcome.Ignored -> SpiralStrings.screen_agent_activity_filter_ignored
    ActivityOutcome.Other -> SpiralStrings.screen_agent_activity_outcome_other
}

/** Why a card asks the owner. [ApprovalCardText.Keywords] takes the words. */
@StringRes
internal fun ApprovalCardText.res(): Int = when (this) {
    ApprovalCardText.FirstContact -> SpiralStrings.screen_approval_detail_escalation_first_contact
    ApprovalCardText.ColdOutreach -> SpiralStrings.screen_approval_detail_escalation_cold_outreach
    ApprovalCardText.EveryReply -> SpiralStrings.screen_approval_detail_escalation_every_reply
    ApprovalCardText.Keywords -> SpiralStrings.screen_approval_detail_escalation_keywords
    ApprovalCardText.RuleMatch -> SpiralStrings.screen_approval_detail_escalation_rule_match
    ApprovalCardText.BlockSender -> SpiralStrings.screen_approval_detail_escalation_block_sender
    ApprovalCardText.Unknown -> SpiralStrings.screen_approval_detail_escalation_unknown
}

/** An alert's title; `null` for upstream's generic error. */
@StringRes
internal fun ApprovalAlert.titleRes(): Int? = when (this) {
    ApprovalAlert.SendFailed -> SpiralStrings.screen_approval_detail_send_failed_title
    ApprovalAlert.BlockFailed -> SpiralStrings.screen_approval_detail_block_failed_title
    ApprovalAlert.TargetBlocked -> SpiralStrings.screen_approval_detail_target_blocked_title
    ApprovalAlert.AgentPaused -> SpiralStrings.screen_approval_detail_agent_paused_title
    ApprovalAlert.AlreadyClosed -> SpiralStrings.screen_approval_detail_already_closed_title
    ApprovalAlert.NotFound -> SpiralStrings.screen_approval_detail_not_found_title
    ApprovalAlert.Generic -> null
}

/** An alert's message; `null` for upstream's generic error, whose words the card gives. */
@StringRes
internal fun ApprovalAlert.messageRes(): Int? = when (this) {
    // Recorded, not delivered, and nothing resends it (W5 § 5.3, G3): the words say so, and no Retry is offered
    ApprovalAlert.SendFailed -> SpiralStrings.screen_approval_detail_send_failed_subtitle
    ApprovalAlert.BlockFailed -> SpiralStrings.screen_approval_detail_block_failed_message
    ApprovalAlert.TargetBlocked -> SpiralStrings.screen_approval_detail_target_blocked_message
    ApprovalAlert.AgentPaused -> SpiralStrings.screen_approval_detail_agent_paused_message
    ApprovalAlert.AlreadyClosed -> SpiralStrings.screen_approval_detail_already_closed_message
    ApprovalAlert.NotFound -> SpiralStrings.screen_approval_detail_not_found_message
    ApprovalAlert.Generic -> null
}
