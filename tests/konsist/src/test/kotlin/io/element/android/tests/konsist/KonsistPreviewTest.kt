/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.tests.konsist

import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFunctionDeclaration
import com.lemonappdev.konsist.api.ext.list.withAllAnnotationsOf
import com.lemonappdev.konsist.api.ext.list.withName
import com.lemonappdev.konsist.api.ext.list.withNameEndingWith
import com.lemonappdev.konsist.api.ext.list.withoutName
import com.lemonappdev.konsist.api.verify.assertEmpty
import com.lemonappdev.konsist.api.verify.assertTrue
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import org.junit.Test

class KonsistPreviewTest {
    @Test
    fun `Functions with '@PreviewsDayNight' annotation should have 'Preview' suffix`() {
        Konsist
            .scopeFromProject()
            .functions()
            .withAllAnnotationsOf(PreviewsDayNight::class)
            .assertTrue {
                it.hasNameEndingWith("Preview") &&
                    it.hasNameEndingWith("LightPreview").not() &&
                    it.hasNameEndingWith("DarkPreview").not() &&
                    it.hasNameEndingWith("BlackPreview").not()
            }
    }

    @Test
    fun `Check functions with 'A11yPreview'`() {
        Konsist
            .scopeFromProject()
            .functions()
            .withNameEndingWith("A11yPreview")
            .assertTrue(
                additionalMessage = "Functions with 'A11yPreview' suffix should have '@Preview' annotation and not '@PreviewsDayNight'," +
                    " should contain 'ElementPreview' composable," +
                    " should contain the tested view" +
                    " and should be internal."
            ) {
                val testedView = it.name.removeSuffix("A11yPreview")
                (it.text.contains("$testedView(") || it.text.contains("ContentToPreview(")) &&
                    it.hasAllAnnotationsOf(PreviewsDayNight::class).not() &&
                    it.text.contains("ElementPreview") &&
                    it.hasInternalModifier
            }
    }

    @Test
    fun `Functions with '@PreviewsDayNight' annotation should contain 'ElementPreview' composable`() {
        Konsist
            .scopeFromProject()
            .functions()
            .withAllAnnotationsOf(PreviewsDayNight::class)
            // We can't check Enterprise previews because they are in a different repo, and they aren't present for FOSS
            .withoutEnterpriseFunctions()
            .assertTrue {
                it.text.contains("ElementPreview") ||
                    it.text.contains("ElementTimelineItemPreview")
            }
    }

    @Test
    fun `Functions with '@PreviewsDayNight' are internal`() {
        Konsist
            .scopeFromProject()
            .functions()
            .withAllAnnotationsOf(PreviewsDayNight::class)
            .assertTrue {
                it.hasInternalModifier
            }
    }

    private val previewNameExceptions = listOf(
        "AiConsentViewObscuredTouchPreview", // AGENT-PLATFORM: AiConsentView with why a dropped obscured touch did nothing, below Android 12 (F13)
        "ApprovalViewObscuredTouchPreview", // AGENT-PLATFORM: ApprovalView with why a dropped obscured touch did nothing, below Android 12 (F13)
        "AssistantPageSheetPreview", // AGENT-PLATFORM: AssistantsSheetContent in the call with one's own assistant (A4b)
        "AssistantsPillOnVideoPreview", // AGENT-PLATFORM: AssistantsPill on a video call, dark in the light theme too
        "AssistantsSheetPreview", // AGENT-PLATFORM: AssistantsSheetContent, the sheet without its window (A3b)
        "AsyncIndicatorFailurePreview",
        "AsyncIndicatorLoadingPreview",
        "AvatarPickerSizesPreview",
        "AvatarPickerViewPreview",
        "AvatarPickerViewRtlPreview",
        "BackgroundVerticalGradientDisabledPreview",
        "BackgroundVerticalGradientPreview",
        "CallAssistantPagePreview", // AGENT-PLATFORM: CallScreenView with one's own assistant alone (A4b)
        "CallAssistantPageWithSheetPreview", // AGENT-PLATFORM: the same under its sheet (A4b)
        "CallScreenAssistantsPreview", // AGENT-PLATFORM: CallScreenView with the assistants' pill (A3b)
        "CallScreenGroupPreview", // AGENT-PLATFORM: CallScreenView of a group call, Focus and Spotlight (K4)
        "CallScreenPipPreview", // AGENT-PLATFORM: CallScreenView in picture-in-picture, at a PiP window's size (K3-7)
        "CallScreenPipSizesPreview", // AGENT-PLATFORM: the same at the smallest, the stretched and the low sizes (1.0.1)
        "CallScreenSwappedPreview", // AGENT-PLATFORM: CallScreenView with our own picture large (1.0.1)
        "CallScreenTranslateGroupPreview", // AGENT-PLATFORM: CallScreenView of a group heard translated (A2b)
        "CallScreenTranslatePreview", // AGENT-PLATFORM: CallScreenView with the translate button and the capsule (A2b)
        "CallScreenTwoCallsPreview", // AGENT-PLATFORM: CallScreenView with a held call and a ring's banner, apart from the approved ones (K3-8)
        "CallWithAssistantsSheetPreview", // AGENT-PLATFORM: CallScreenView under the assistants' sheet (A3b)
        "ColorAliasesPreview",
        "EmojiItemWithPopupPreview",
        "EmojiPickerViewWithBackspacePreview",
        "FocusedEventPreview",
        "GradientFloatingActionButtonCircleShapePreview",
        "HeaderFooterPageScrollablePreview",
        "HeaderPresenceLinePreview", // AGENT-PLATFORM: SpiralHeaderSubtitle with a direct chat's presence (P1)
        "HomeTopBarMultiAccountPreview",
        "HomeTopBarSpaceFiltersSelectedPreview",
        "HomeTopBarSpacesPreview",
        "HomeTopBarWithIndicatorPreview",
        "HomeTopBarWithStatusPreview",
        "HtmlMessageContentWithMentionDisplayNamesPreview",
        "IconsOtherPreview",
        "LaunchLogoLayerFadeAwayPreview", // AGENT-PLATFORM: the cold start's logo halfway through leaving, beside its covering preview
        "MarkdownTextComposerEditPreview",
        "MatrixBadgeAtomInfoPreview",
        "MatrixBadgeAtomNegativePreview",
        "MatrixBadgeAtomNeutralPreview",
        "MatrixBadgeAtomNeutralWrappingPreview",
        "MatrixBadgeAtomPositivePreview",
        "MemberRowsPresencePreview", // AGENT-PLATFORM: RoomMemberListView with its rows' presence (P1)
        "MentionSpanThemeInTimelinePreview",
        "MessageComposerViewVoicePreview",
        "MessagesReactionButtonAddPreview",
        "MessagesReactionButtonExtraPreview",
        "MessagesViewSelectionModePreview",
        "MessagesViewWithIdentityChangePreview",
        "NotEditableToolRowPreview", // AGENT-PLATFORM: ToolsSheetView with a tool the form can't say, apart from the approved looks (W6 § 4.1)
        "PendingMemberRowWithLongNamePreview",
        "PinUnlockViewInAppPreview",
        "ProgressDialogWithContentPreview",
        "ProgressDialogWithTextAndContentPreview",
        "ReadReceiptBottomSheetPreview",
        "SasEmojisPreview",
        "SecureBackupSetupViewChangePreview",
        "SelectedUserCannotRemovePreview",
        "SelectionIndicatorSelectedPreview",
        "SpaceMembersViewNoHeroesPreview",
        "SpiralCallTileLengthsPreview", // AGENT-PLATFORM: SpiralCallTileView's ended calls with a length, joined by the language's separator
        "SpiralCallTileMissedPreview", // AGENT-PLATFORM: SpiralCallTileView's ring before the room has the call, and what I missed
        "SpiralDraftFileViewPreview", // AGENT-PLATFORM: SpiralDraftView whose code is a file: read, ready, gone, not read now (1.0.5)
        "SpiralDraftStartFailedPreview", // AGENT-PLATFORM: SpiralDraftView whose preview's starts ran out, with Retry (1.0.5)
        "SpiralEditProfileBioPreview", // AGENT-PLATFORM: EditUserProfileView with the states of one's own bio (1.0.1)
        "SpiralHeaderConnectingPreview", // AGENT-PLATFORM: SpiralHeaderSubtitle's «Connecting…» in the room's top bar
        "SpiralHeaderVerifiedPreview", // AGENT-PLATFORM: the room's top bar with its verified badge on the name's line
        "SpiralInviteUnlimitedPreview", // AGENT-PLATFORM: SpiralInviteView of an account without a limit, apart from the approved ten seats (1.0.1)
        "SpiralLinkedAccountNoticeRowPreview", // AGENT-PLATFORM: SpiralNoticeRow's cards of the account, a column of their own (G6)
        "SpiralLiveRowFileGonePreview", // AGENT-PLATFORM: SpiralPostView's live row whose file the server no longer has (D10)
        "SpiralLiveRowWaitingPreview", // AGENT-PLATFORM: SpiralPostView's live row, try again and Tap to open (W9 § 4.10, § 8.7)
        "SpiralLiveRowWidePreview", // AGENT-PLATFORM: SpiralPostView's live row in the widest posts (W9 § 4.10, § 8.7)
        "SpiralPostFallbackCardLongTextPreview", // AGENT-PLATFORM: SpiralPostView's fallback card with a long body (W9 § 9)
        "SpiralPostFallbackCardPreview", // AGENT-PLATFORM: SpiralPostView's fallback card, each reason (W9 § 9)
        "SpiralPostFramePreview", // AGENT-PLATFORM: a running post's row with its expand disc (W9 § 4.8)
        "SpiralPostFullScreenMovingPreview", // AGENT-PLATFORM: SpiralPostFullScreen while the app moves into it (W9 § 4.8)
        "SpiralPostNotOpenedCardPreview", // AGENT-PLATFORM: a post sent in the clear, and waiting for its room (B3)
        "SpiralPostStandInMovingPreview", // AGENT-PLATFORM: SpiralPostViewerStandIn with the row's picture while the app moves in (W9 § 4.7)
        "SpiralPostStandInReopenedPreview", // AGENT-PLATFORM: SpiralPostViewerStandIn in a viewer reopened after a recreation (W9 § 4.7)
        "SpiralResolveSheetPreview", // AGENT-PLATFORM: ResolveVerifiedUserSendFailureView with Spiral's Discard and its failure (1.0.5)
        "SpiralRoomDetailsDmLoadingPreview", // AGENT-PLATFORM: a state of SpiralRoomDetailsView with a name of its own (A17-3; Spiral's view since A16-2)
        "SpiralStartViewObscuredTouchPreview", // AGENT-PLATFORM: SpiralStartView's invitation offer saying why an obscured touch did nothing (F13)
        "SpiralWidePostFallbackCardPreview", // AGENT-PLATFORM: SpiralPostView's fallback card in the widest posts (W9 § 9)
        "SpiralWidePostViewPreview", // AGENT-PLATFORM: SpiralPostView's widest cards, recorded apart from the approved ones (I2b)
        "SpokenLanguagePageSearchPreview", // AGENT-PLATFORM: SpokenLanguagePage with something typed (A2b)
        "SyncStateViewServerUnreachablePreview",
        "TextComposerAddCaptionPreview",
        "TextComposerCaptionPreview",
        "TextComposerEditCaptionPreview",
        "TextComposerEditNotEncryptedPreview",
        "TextComposerEditPreview",
        "TextComposerFormattingNotEncryptedPreview",
        "TextComposerFormattingPreview",
        "TextComposerLinkDialogCreateLinkPreview",
        "TextComposerLinkDialogCreateLinkWithoutTextPreview",
        "TextComposerLinkDialogEditLinkPreview",
        "TextComposerReplyPreview",
        "TextComposerSimpleNotEncryptedPreview",
        "TextComposerSimplePreview",
        "TextComposerVoiceNotEncryptedPreview",
        "TextComposerVoicePreview",
        "TextComposerWithEmojiButtonPreview",
        "TextFieldDialogWithErrorPreview",
        "TimelineItemAttachmentsViewScanningContentFailedPreview",
        "TimelineItemAudioViewScanningContentPreview",
        "TimelineItemEventRowForDirectRoomPreview",
        "TimelineItemEventRowShieldPreview",
        "TimelineItemEventRowTimestampPreview",
        "TimelineItemEventRowUtdPreview",
        "TimelineItemEventRowWithGalleryPreview",
        "TimelineItemEventRowWithManyReactionsPreview",
        "TimelineItemEventRowWithRRPreview",
        "TimelineItemEventRowWithReplyPreview",
        "TimelineItemEventRowWithThreadSummaryPreview",
        "TimelineItemFileViewScanningContentPreview",
        "TimelineItemGalleryViewScanningContentFailedPreview",
        "TimelineItemGroupedEventsRowContentCollapsePreview",
        "TimelineItemGroupedEventsRowContentExpandedPreview",
        "TimelineItemImageViewHideMediaContentPreview",
        "TimelineItemImageViewScanningContentPreview",
        "TimelineItemRedactedMessagesGroupPreview",
        "TimelineItemScanningContentFailedPreview",
        "TimelineItemScanningContentNotFoundPreview",
        "TimelineItemScanningContentWithInvalidRepliesPreview",
        "TimelineItemScanningContentWithRepliesFailedPreview",
        "TimelineItemStickerViewScanningContentPreview",
        "TimelineItemVideoViewHideMediaContentPreview",
        "TimelineItemVideoViewScanningContentPreview",
        "TimelineItemVoiceViewScanningContentPreview",
        "TimelineItemVoiceViewUnifiedPreview",
        "TimelineViewMessageShieldPreview",
        "TimelineViewSelectionModePreview",
        "TimelineViewWithReadMarkerBothIndicatorsPreview",
        "TimelineViewWithReadMarkerJumpToUnreadIndicatorOnlyPreview",
        "UserAvatarColorsPreview",
        "UserProfileHeaderSectionWithVerificationViolationPreview",
        "UserProfilePresencePreview", // AGENT-PLATFORM: SpiralUserProfileView with the presence line (P1)
        "VoiceItemViewPlayPreview",
    )

    @Test
    fun `previewNameExceptions is sorted alphabetically`() {
        assertThat(previewNameExceptions.sorted()).isEqualTo(previewNameExceptions)
    }

    @Test
    fun `previewNameExceptions only contains existing functions`() {
        val names = previewNameExceptions
            .toMutableSet()
        Konsist
            .scopeFromProject()
            .functions()
            .withAllAnnotationsOf(PreviewsDayNight::class)
            .withName(previewNameExceptions)
            .forEach { function ->
                names.remove(function.name)
            }
        assertThat(names).isEmpty()
    }

    @Test
    fun `Functions with '@PreviewsDayNight' have correct name`() {
        Konsist
            .scopeFromProject()
            .functions()
            .withAllAnnotationsOf(PreviewsDayNight::class)
            .withoutName(previewNameExceptions)
            // We can't check Enterprise previews because they are in a different repo, and they aren't present for FOSS
            .withoutEnterpriseFunctions()
            .assertTrue(
                additionalMessage = "Functions for Preview should be named like this: <ViewUnderPreview>Preview. " +
                    "Exception can be added to the test, for multiple Previews of the same view",
            ) {
                val testedView = if (it.name.endsWith("RtlPreview")) {
                    it.name.removeSuffix("RtlPreview")
                } else {
                    it.name.removeSuffix("Preview")
                }
                it.name.endsWith("Preview") &&
                    (it.text.contains("$testedView(") ||
                        it.text.contains("$testedView {") ||
                        it.text.contains("ContentToPreview("))
            }
    }

    @Test
    fun `Ensure that '@PreviewLightDark' is not used`() {
        Konsist
            .scopeFromProject()
            .functions()
            .withAllAnnotationsOf(PreviewLightDark::class)
            .assertEmpty(
                additionalMessage = "Use '@PreviewsDayNight' instead of '@PreviewLightDark', or else screenshot(s) will not be generated.",
            )
    }
}

private fun List<KoFunctionDeclaration>.withoutEnterpriseFunctions() = filter { function ->
    function.packagee?.hasNameStartingWith("io.element.android.enterprise") != true
}
