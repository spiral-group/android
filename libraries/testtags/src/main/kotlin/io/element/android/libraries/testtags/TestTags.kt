/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.testtags

@JvmInline
value class TestTag internal constructor(val value: String)

object TestTags {
    /**
     * OnBoarding screen.
     */
    val onBoardingSignIn = TestTag("onboarding-sign_in")

    /**
     * Login screen.
     */
    val loginChangeServer = TestTag("login-change_server")
    val loginEmailUsername = TestTag("login-email_username")
    val loginPassword = TestTag("login-password")
    val loginContinue = TestTag("login-continue")

    /**
     * Verification screen.
     */
    val recoveryKey = TestTag("verification-recovery_key")
    val customRecoveryPassphrase = TestTag("verification-custom_recovery_passphrase")
    val customRecoveryPassphraseConfirm = TestTag("verification-custom_recovery_passphrase_confirm")

    /**
     * Sign out screen.
     */
    val signOut = TestTag("sign-out-submit")

    /**
     * Change server screen.
     */
    val changeServerServer = TestTag("change_server-server")

    /**
     * Room list / Home screen.
     */
    val homeScreenSettings = TestTag("home_screen-settings")
    val homeScreenClearFilters = TestTag("home_screen-clear_filters")

    /**
     * Settings screen.
     */
    val settingsUserProfile = TestTag("settings-user_profile")

    /**
     * Room detail screen.
     */
    val roomDetailAvatar = TestTag("room_detail-avatar")

    /**
     * Room member screen.
     */
    val memberDetailAvatar = TestTag("member_detail-avatar")

    /**
     * Edit avatar.
     */
    val editAvatar = TestTag("edit-avatar")

    /**
     * Welcome screen.
     */
    val welcomeScreenTitle = TestTag("welcome_screen-title")

    /**
     * TextEditor.
     */
    val textEditor = TestTag("text_editor")

    /**
     * EditText inside the MarkdownTextInput.
     */
    val plainTextEditor = TestTag("plain_text_editor")

    /**
     * Message bubble.
     */
    val messageBubble = TestTag("message_bubble")

    /**
     * Message Read Receipts.
     */
    val messageReadReceipts = TestTag("message_read_receipts")

    /**
     * Dialogs.
     */
    val dialogPositive = TestTag("dialog-positive")
    val dialogNegative = TestTag("dialog-negative")
    val dialogNeutral = TestTag("dialog-neutral")

    /**
     * Floating Action Button.
     */
    val floatingActionButton = TestTag("floating-action-button")

    /**
     * Timeline jump-to-position buttons (long-press exposes "Mark as read").
     */
    val jumpToUnreadButton = TestTag("jump-to-unread-button")
    val jumpToBottomButton = TestTag("jump-to-bottom-button")

    /**
     * Timeline.
     */
    val timeline = TestTag("timeline")

    /**
     * Timeline item.
     */
    val timelineItemSenderAvatar = TestTag("timeline_item-sender_avatar")
    val timelineItemSenderName = TestTag("timeline_item-sender_name")

    /**
     * Search field.
     */
    val searchTextField = TestTag("search_text_field")

    /**
     * Generic call to action.
     */
    val callToAction = TestTag("call_to_action")

    /**
     * Room address field.
     *
     */
    val roomAddressField = TestTag("room_address_field")

    val confirmInviteUnknown = TestTag("confirm_invite_unknown")

    // AGENT-PLATFORM: Spiral's screens, for tools/spiral/e2e (spiral_<screen>-<action>)
    val spiralStartCreateAccount = TestTag("spiral_start-create_account") // AGENT-PLATFORM: as above
    val spiralStartSignIn = TestTag("spiral_start-sign_in") // AGENT-PLATFORM: as above
    val spiralSettingsSignOut = TestTag("spiral_settings-sign_out") // AGENT-PLATFORM: as above
    val spiralSignOutLoading = TestTag("spiral_sign_out-loading") // AGENT-PLATFORM: as above
    val spiralPrivacyAiConsent = TestTag("spiral_privacy-ai_consent") // AGENT-PLATFORM: as above
    val spiralSettingsDeviceId = TestTag("spiral_settings-device_id") // AGENT-PLATFORM: as above
    val spiralSettingsSecurity = TestTag("spiral_settings-security") // AGENT-PLATFORM: as above
    val spiralSettingsYourData = TestTag("spiral_settings-your_data") // AGENT-PLATFORM: as above
    val spiralSettingsDeleteAccount = TestTag("spiral_settings-delete_account") // AGENT-PLATFORM: as above
    val spiralDeleteAccountButton = TestTag("spiral_delete_account-delete") // AGENT-PLATFORM: as above
    val spiralSettingsShareProfile = TestTag("spiral_settings-share_profile") // AGENT-PLATFORM: as above
    val spiralSettingsUserStatus = TestTag("spiral_settings-user_status") // AGENT-PLATFORM: as above
    val spiralSettingsUserStatusPlaceholder = TestTag("spiral_settings-user_status_placeholder") // AGENT-PLATFORM: as above
    val spiralSettingsAppearance = TestTag("spiral_settings-appearance") // AGENT-PLATFORM: as above
    val spiralSettingsReportProblem = TestTag("spiral_settings-report_problem") // AGENT-PLATFORM: as above
    val spiralSettingsInvite = TestTag("spiral_settings-invite") // AGENT-PLATFORM: as above
    val spiralInviteWelcomeMessage = TestTag("spiral_invite_welcome-message") // AGENT-PLATFORM: as above
    val spiralInviteWelcomeLater = TestTag("spiral_invite_welcome-later") // AGENT-PLATFORM: as above
    val spiralInviteInvitedBy = TestTag("spiral_invite-invited_by") // AGENT-PLATFORM: as above
    val spiralInviteSeats = TestTag("spiral_invite-seats") // AGENT-PLATFORM: as above
    val spiralInviteLink = TestTag("spiral_invite-link") // AGENT-PLATFORM: as above
    val spiralInviteCopy = TestTag("spiral_invite-copy") // AGENT-PLATFORM: as above
    val spiralInviteShare = TestTag("spiral_invite-share") // AGENT-PLATFORM: as above
    val spiralChatsRow = TestTag("spiral_chats-row") // AGENT-PLATFORM: as above
    val spiralCallsList = TestTag("spiral_calls-list") // AGENT-PLATFORM: as above
    val spiralCallsResults = TestTag("spiral_calls-results") // AGENT-PLATFORM: as above
    val spiralCallsRow = TestTag("spiral_calls-row") // AGENT-PLATFORM: as above
    val spiralCallsRowOutgoing = TestTag("spiral_calls-row-outgoing") // AGENT-PLATFORM: as above
    val spiralContactsList = TestTag("spiral_contacts-list") // AGENT-PLATFORM: as above
    val spiralContactsPlaceholder = TestTag("spiral_contacts-placeholder") // AGENT-PLATFORM: as above
    val spiralPhoneNumberKept = TestTag("spiral_phone-number-kept") // AGENT-PLATFORM: as above
    val spiralContactsRow = TestTag("spiral_contacts-row") // AGENT-PLATFORM: as above
    val spiralSettingsPhoneNumber = TestTag("spiral_settings-phone_number") // AGENT-PLATFORM: as above
    val spiralFeedPost = TestTag("spiral_feed-post") // AGENT-PLATFORM: as above
    val spiralFeedPostMenu = TestTag("spiral_feed-post_menu") // AGENT-PLATFORM: as above
    val spiralFeedLike = TestTag("spiral_feed-like") // AGENT-PLATFORM: as above
    val spiralFeedList = TestTag("spiral_feed-list") // AGENT-PLATFORM: as above
    val spiralFeedPill = TestTag("spiral_feed-new_posts") // AGENT-PLATFORM: as above
    val spiralFeedRetry = TestTag("spiral_feed-retry") // AGENT-PLATFORM: as above
    val spiralFeedBell = TestTag("spiral_feed-bell") // AGENT-PLATFORM: as above
    val spiralFeedBellCount = TestTag("spiral_feed-bell_count") // AGENT-PLATFORM: as above
    val spiralFeedOwnPosts = TestTag("spiral_feed-own_posts") // AGENT-PLATFORM: as above
    val spiralFeedPending = TestTag("spiral_feed-pending") // AGENT-PLATFORM: as above
    val spiralFeedReadMore = TestTag("spiral_feed-read_more") // AGENT-PLATFORM: as above
    val spiralFeedHideProgress = TestTag("spiral_feed-hide_progress") // AGENT-PLATFORM: as above
    val spiralFeedComposerText = TestTag("spiral_feed_composer-text") // AGENT-PLATFORM: as above
    val spiralFeedComposerPost = TestTag("spiral_feed_composer-post") // AGENT-PLATFORM: as above
    val spiralFeedRulesAgree = TestTag("spiral_feed_rules-agree") // AGENT-PLATFORM: as above
    val spiralFeedPostPage = TestTag("spiral_feed_post-page") // AGENT-PLATFORM: as above
    val spiralFeedCommentField = TestTag("spiral_feed_post-comment_field") // AGENT-PLATFORM: as above
    val spiralFeedCommentSend = TestTag("spiral_feed_post-comment_send") // AGENT-PLATFORM: as above
    val spiralFeedAuthorPage = TestTag("spiral_feed_author-page") // AGENT-PLATFORM: as above
    val spiralFeedAuthorMessage = TestTag("spiral_feed_author-message") // AGENT-PLATFORM: as above
    val spiralFeedLikersList = TestTag("spiral_feed_likers-list") // AGENT-PLATFORM: as above
    val spiralFeedActivityList = TestTag("spiral_feed_activity-list") // AGENT-PLATFORM: as above
    val spiralFeedActivityNotices = TestTag("spiral_feed_activity-notices") // AGENT-PLATFORM: as above
    val spiralFeedActivityEntry = TestTag("spiral_feed_activity-entry") // AGENT-PLATFORM: as above
    val spiralFeedActivityPlaceholders = TestTag("spiral_feed_activity-placeholders") // AGENT-PLATFORM: as above
    val spiralFeedNoticesPlaceholders = TestTag("spiral_feed_notices-placeholders") // AGENT-PLATFORM: as above
    val spiralFeedNoticesList = TestTag("spiral_feed_notices-list") // AGENT-PLATFORM: as above
    val spiralFeedNotice = TestTag("spiral_feed_notices-notice") // AGENT-PLATFORM: as above
    val spiralFeedNoticeViewPost = TestTag("spiral_feed_notices-view_post") // AGENT-PLATFORM: as above
    val spiralFeedReportSend = TestTag("spiral_feed_report-send") // AGENT-PLATFORM: as above
    val spiralFeedReportDetail = TestTag("spiral_feed_report-detail") // AGENT-PLATFORM: as above
    val spiralFeedReportReason = TestTag("spiral_feed_report-reason") // AGENT-PLATFORM: as above
    val spiralFeedNotificationSettings = TestTag("spiral_feed-notification_settings") // AGENT-PLATFORM: as above
    val spiralChatsInvite = TestTag("spiral_chats-invite") // AGENT-PLATFORM: as above
    val spiralChatsAssistantStart = TestTag("spiral_chats-assistant_start") // AGENT-PLATFORM: as above
    val spiralAiConsentAllow = TestTag("spiral_ai_consent-allow") // AGENT-PLATFORM: as above
    val spiralAiConsentNotNow = TestTag("spiral_ai_consent-not_now") // AGENT-PLATFORM: as above
    val spiralAiConsentToolContext = TestTag("spiral_ai_consent-tool_context") // AGENT-PLATFORM: as above
    val spiralObscuredTouchMessage = TestTag("spiral_obscured_touch-message") // AGENT-PLATFORM: as above
    val spiralNotificationsAllow = TestTag("spiral_notifications-allow") // AGENT-PLATFORM: as above
    val spiralNotificationsNotNow = TestTag("spiral_notifications-not_now") // AGENT-PLATFORM: as above
    val spiralAgentsRow = TestTag("spiral_agents-row") // AGENT-PLATFORM: as above
    val spiralAgentsBell = TestTag("spiral_agents-bell") // AGENT-PLATFORM: as above
    val spiralAgentsRetry = TestTag("spiral_agents-retry") // AGENT-PLATFORM: as above
    val spiralAgentEdit = TestTag("spiral_agent-edit") // AGENT-PLATFORM: as above
    val spiralAgentPause = TestTag("spiral_agent-pause") // AGENT-PLATFORM: as above
    val spiralAgentMessage = TestTag("spiral_agent-message") // AGENT-PLATFORM: as above
    val spiralAgentAddToChat = TestTag("spiral_agent-add_to_chat") // AGENT-PLATFORM: as above
    val spiralAgentEditName = TestTag("spiral_agent_edit-name") // AGENT-PLATFORM: as above
    val spiralAgentEditSave = TestTag("spiral_agent_edit-save") // AGENT-PLATFORM: as above
    val spiralAgentSettingsSave = TestTag("spiral_agent_settings-save") // AGENT-PLATFORM: as above
    val spiralAgentSettingsOwnerName = TestTag("spiral_agent_settings-owner_name") // AGENT-PLATFORM: as above
    val spiralAgentSettingsTone = TestTag("spiral_agent_settings-tone") // AGENT-PLATFORM: as above
    val spiralAgentSettingsToneText = TestTag("spiral_agent_settings-tone_text") // AGENT-PLATFORM: as above
    val spiralAgentSettingsGreeting = TestTag("spiral_agent_settings-greeting") // AGENT-PLATFORM: as above
    val spiralAgentSettingsVisitorGreeting = TestTag("spiral_agent_settings-visitor_greeting") // AGENT-PLATFORM: as above
    val spiralAgentSettingsSearch = TestTag("spiral_agent_settings-search") // AGENT-PLATFORM: as above
    val spiralAgentSettingsLanguage = TestTag("spiral_agent_settings-language") // AGENT-PLATFORM: as above
    val spiralAgentBlockedRow = TestTag("spiral_agent_blocked-row") // AGENT-PLATFORM: as above
    val spiralRoomToolsSheet = TestTag("spiral_room_tools-sheet") // AGENT-PLATFORM: as above
    val spiralRoomToolsRow = TestTag("spiral_room_tools-row") // AGENT-PLATFORM: as above
    val spiralRoomToolsAddAgent = TestTag("spiral_room_tools-add_agent") // AGENT-PLATFORM: as above
    val spiralRoomToolsKind = TestTag("spiral_room_tools-kind") // AGENT-PLATFORM: as above
    val spiralRoomToolsConfirm = TestTag("spiral_room_tools-confirm") // AGENT-PLATFORM: as above
    val spiralRoomToolsTurnOff = TestTag("spiral_room_tools-turn_off") // AGENT-PLATFORM: as above
    val spiralRoomToolsBanner = TestTag("spiral_room_tools-banner") // AGENT-PLATFORM: as above
    val spiralRoomToolsAgentRow = TestTag("spiral_room_tools-agent_row") // AGENT-PLATFORM: as above
    val spiralCallTranslationRows = TestTag("spiral_call_translation-rows") // AGENT-PLATFORM: the chat's call translation, what its page holds
    val spiralRoomToolsAgentJoining = TestTag("spiral_room_tools-agent_joining") // AGENT-PLATFORM: as above
    val spiralAgentUsageCard = TestTag("spiral_agent_usage-card") // AGENT-PLATFORM: as above
    val spiralHubNeedsActionRow = TestTag("spiral_hub-needs_action_row") // AGENT-PLATFORM: as above
    val spiralHubVisitorRow = TestTag("spiral_hub-visitor_row") // AGENT-PLATFORM: as above
    val spiralApprovalApprove = TestTag("spiral_approval-approve") // AGENT-PLATFORM: as above
    val spiralApprovalReject = TestTag("spiral_approval-reject") // AGENT-PLATFORM: as above
    val spiralApprovalEdit = TestTag("spiral_approval-edit") // AGENT-PLATFORM: as above
    val spiralApprovalBlockTop = TestTag("spiral_approval-block_top") // AGENT-PLATFORM: a closed block request's top, of one height
    val spiralApprovalDraftField = TestTag("spiral_approval-draft_field") // AGENT-PLATFORM: as above
    val spiralApprovalSave = TestTag("spiral_approval-save") // AGENT-PLATFORM: as above
    val spiralApprovalCancelEdit = TestTag("spiral_approval-cancel_edit") // AGENT-PLATFORM: as above
    val spiralApprovalDone = TestTag("spiral_approval-done") // AGENT-PLATFORM: as above
    val spiralApprovalRetry = TestTag("spiral_approval-retry") // AGENT-PLATFORM: as above
    val spiralClosedCheckAgain = TestTag("spiral_closed-check_again") // AGENT-PLATFORM: the closed app's screen
    val spiralClosedSource = TestTag("spiral_closed-source") // AGENT-PLATFORM: as above
    val spiralClosedOpenStore = TestTag("spiral_closed-open_store") // AGENT-PLATFORM: as above
    val spiralClosedAccounts = TestTag("spiral_closed-accounts") // AGENT-PLATFORM: as above
    val spiralClosedSignIn = TestTag("spiral_closed-sign_in") // AGENT-PLATFORM: as above
    val spiralClosedExport = TestTag("spiral_closed-export") // AGENT-PLATFORM: as above
    val spiralClosedSignOut = TestTag("spiral_closed-sign_out") // AGENT-PLATFORM: as above
    val spiralClosedDelete = TestTag("spiral_closed-delete") // AGENT-PLATFORM: as above
    val spiralClosedDeveloperSettings = TestTag("spiral_closed-developer_settings") // AGENT-PLATFORM: as above
}
