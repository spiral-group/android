/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.PlaceholderBar
import io.element.android.features.agents.impl.common.PlaceholderListRow
import io.element.android.features.agents.impl.common.ProfileName
import io.element.android.features.agents.impl.common.RelativeTimeStyle
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.agents.impl.common.messageRes
import io.element.android.features.agents.impl.common.relativeTime
import io.element.android.features.agents.impl.common.res
import io.element.android.features.agents.impl.common.roomLabelText
import io.element.android.features.agents.impl.common.silentPlaceholder
import io.element.android.features.agents.impl.common.titleRes
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.rules.AfterAlert
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.isolatedLtr
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.designsystem.utils.HideOverlays
import io.element.android.libraries.designsystem.utils.ObscuredTouchConfirmationDialog
import io.element.android.libraries.designsystem.utils.ObscuredTouchMessage
import io.element.android.libraries.designsystem.utils.ObscuredTouchNotice
import io.element.android.libraries.designsystem.utils.dropObscuredTouches
import io.element.android.libraries.designsystem.utils.rememberObscuredTouchNotice
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlin.time.Instant
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

/**
 * The card (W5 § 5): what kind it is and whom it is about, the draft, where and why, and the decision bar under the list. A screen
 * reader reads the card before the bar. No Report here (AD42).
 */
@Composable
fun ApprovalView(
    state: ApprovalState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    obscuredTouches: ObscuredTouchNotice = rememberObscuredTouchNotice(),
) {
    // One tap decides here: no other app draws over the card (security baseline F13)
    HideOverlays()
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_approval_detail_title),
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        // The bar after the list in the tree, so that it is read after the card and never focused first
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            LazyColumn(modifier = Modifier.weight(1f)) {
                when (val load = state.load) {
                    ApprovalLoad.Loading -> item(key = "loading") { LoadingCard() }
                    ApprovalLoad.Failed -> item(key = "failed") {
                        Message(
                            title = stringResource(SpiralStrings.screen_approval_detail_failed_title),
                            message = stringResource(SpiralStrings.screen_approval_detail_failed_subtitle),
                            onRetry = { state.eventSink(ApprovalEvent.RetryRead) },
                        )
                    }
                    is ApprovalLoad.Loaded -> card(state, load)
                }
            }
            DecisionBar(state, obscuredTouches)
        }
    }
    (state.decision as? ApprovalDecisionState.Alert)?.let { AlertDialog(it, state.eventSink) }
    ClosedAnnouncement(state)
}

/**
 * How a card ended, said once to a screen reader when it closes on screen, as iOS announces `closedAnnouncement`; never for a card
 * opened closed, and not again when its time ticks. The row's words are not a live region: it is drawn anew when the card closes.
 */
@Composable
private fun ClosedAnnouncement(state: ApprovalState) {
    val card = (state.load as? ApprovalLoad.Loaded)?.card?.takeIf { state.isClosedOnScreen && !it.isReadingBlocks }
    val words = when {
        card == null -> null
        card.isBlocked -> stringResource(SpiralStrings.screen_approval_detail_block_blocked_title)
        else -> card.closedOutcome?.let { stringResource(it.textRes()) }
    }
    val view = LocalView.current
    LaunchedEffect(words) {
        // Compose has no announcement of its own; a live region says nothing of a node that is new
        @Suppress("DEPRECATION")
        words?.let(view::announceForAccessibility)
    }
}

private fun LazyListScope.card(state: ApprovalState, load: ApprovalLoad.Loaded) {
    val card = load.card
    item(key = "status") { StatusLines(card, load.reread, state.now, state.eventSink) }
    when (val context = card.context) {
        is ApprovalContext.BlockRequest -> {
            val isBlockedHere = state.decision == ApprovalDecisionState.Blocked
            when {
                // "Block this person?" while it is pending, "Blocked" once this opening blocked them
                card.status == CardStatus.Pending || isBlockedHere -> item(key = "block") { BlockBanner(card, isBlocked = isBlockedHere) }
                // Closed: the blocks decide between "Blocked" and how it ended, in one place of one height
                card.status is CardStatus.Closed -> item(key = "block") { ClosedBlockTop(card, state.now) }
            }
            item(key = "context") { BlockContext(card, context, state) }
            item(key = "reason") { TextSection(stringResource(SpiralStrings.screen_approval_detail_block_reason_title), context.reason) }
            context.message?.let { message ->
                item(key = "message") { TextSection(stringResource(SpiralStrings.screen_approval_detail_block_message_title), message) }
            }
        }
        else -> {
            item(key = "heading") { Heading(card) }
            item(key = "draft") { Draft(card, state) }
            item(key = "context") { Context(card, state) }
        }
    }
}

/** Under the heading: a card that can't be decided says why; a read that failed offers Retry. */
@Composable
private fun StatusLines(card: ApprovalCard, reread: CardReread, now: Instant, eventSink: (ApprovalEvent) -> Unit) {
    val outcome = card.closedOutcome
    when (card.status) {
        is CardStatus.Closed -> when {
            // A block request says it in its own place, below: ClosedBlockTop
            card.context is ApprovalContext.BlockRequest -> Unit
            outcome != null -> ClosedStatusRow(outcome, card.approval.decidedAt, now)
            else -> StatusLine(stringResource(SpiralStrings.screen_approval_detail_already_closed_title))
        }
        CardStatus.Unknown -> StatusLine(stringResource(SpiralStrings.notification_spiral_needs_update_body))
        CardStatus.Pending -> Unit
    }
    if (reread == CardReread.Failed) {
        ListItem(
            trailingContent = ListItemContent.Custom {
                TextButton(
                    modifier = Modifier.testTag(TestTags.spiralApprovalRetry),
                    text = stringResource(CommonStrings.action_retry),
                    onClick = { eventSink(ApprovalEvent.RetryRead) },
                )
            },
        ) {
            Text(text = stringResource(CommonStrings.error_unknown), color = ElementTheme.colors.textCriticalPrimary)
        }
    }
}

/** How a closed card ended and when, in the Context rows' style (iOS 2026-11-28, «Статус угорі»). */
@Composable
private fun ClosedStatusRow(outcome: ClosedOutcome, decidedAt: Instant?, now: Instant) {
    ListItem(
        leadingContent = ListItemContent.Icon(IconSource.Vector(outcome.icon())),
        supportingContent = decidedAt?.let { { Text(relativeTime(it, now, RelativeTimeStyle.Full)) } },
    ) {
        Text(stringResource(outcome.textRes()))
    }
}

private fun ClosedOutcome.textRes(): Int = when (this) {
    ClosedOutcome.Approved -> SpiralStrings.screen_approval_detail_closed_approved
    ClosedOutcome.ApprovedWithEdits -> SpiralStrings.screen_approval_detail_closed_edited
    ClosedOutcome.ApprovedNotSent -> SpiralStrings.screen_approval_detail_closed_approved_not_sent
    ClosedOutcome.ApprovedWithEditsNotSent -> SpiralStrings.screen_approval_detail_closed_edited_not_sent
    ClosedOutcome.Rejected -> SpiralStrings.screen_approval_detail_closed_rejected
    ClosedOutcome.NotBlocked -> SpiralStrings.screen_approval_detail_closed_not_blocked
    ClosedOutcome.ClosedUnsent -> SpiralStrings.screen_approval_detail_closed_expired
    ClosedOutcome.ClosedNobodyBlocked -> SpiralStrings.screen_approval_detail_closed_expired_block
}

@Composable
private fun ClosedOutcome.icon(): ImageVector = when (this) {
    ClosedOutcome.Approved -> CompoundIcons.CheckCircle()
    ClosedOutcome.ApprovedWithEdits -> CompoundIcons.Edit()
    ClosedOutcome.ApprovedNotSent, ClosedOutcome.ApprovedWithEditsNotSent -> CompoundIcons.Warning()
    ClosedOutcome.Rejected, ClosedOutcome.NotBlocked -> CompoundIcons.Close()
    ClosedOutcome.ClosedUnsent, ClosedOutcome.ClosedNobodyBlocked -> CompoundIcons.Time()
}

/**
 * A closed block request's top: "Blocked" while its agent blocks the person, else how it ended, and a placeholder while the blocks are
 * read. Always the height of the "Blocked" banner, which an invisible copy of it gives, so nothing under it moves when the blocks answer,
 * whichever way they do.
 */
@Composable
private fun ClosedBlockTop(card: ApprovalCard, now: Instant) {
    Box(modifier = Modifier.testTag(TestTags.spiralApprovalBlockTop)) {
        Box(modifier = Modifier.alpha(0f).clearAndSetSemantics {}) { BlockBanner(card, isBlocked = true) }
        val outcome = card.closedOutcome
        when {
            card.isReadingBlocks -> AfterPlaceholderDelay(modifier = Modifier.matchParentSize().loadingSemantics()) {
                PlaceholderListRow(modifier = Modifier.silentPlaceholder())
            }
            card.isBlocked -> BlockBanner(card, isBlocked = true)
            outcome != null -> ClosedStatusRow(outcome, card.approval.decidedAt, now)
        }
    }
}

@Composable
private fun StatusLine(text: String) {
    Text(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        text = text,
        style = ElementTheme.typography.fontBodyMdMedium,
        color = ElementTheme.colors.textSecondary,
    )
}

/** What kind of card, and whom it is about: a first contact and a cold outreach have one, a generic card none. */
@Composable
private fun Heading(card: ApprovalCard) {
    val counterpart = card.counterpart
    val (icon, title, explainer) = when (card.context) {
        is ApprovalContext.FirstContact -> Triple(
            CompoundIcons.UserProfile(),
            stringResource(SpiralStrings.screen_approval_detail_visitor_title),
            // What approving would do: untrue once nothing can be approved
            stringResource(SpiralStrings.screen_approval_detail_visitor_explainer).takeIf { card.status == CardStatus.Pending },
        )
        // Its warnings are the server's tags and are not shown (W5 § 5.2)
        is ApprovalContext.ColdOutreach -> Triple(CompoundIcons.Send(), stringResource(SpiralStrings.screen_approval_detail_cold_outreach_title), null)
        is ApprovalContext.BlockRequest, is ApprovalContext.Generic, is ApprovalContext.Unknown -> return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(modifier = Modifier.size(24.dp), imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
        Spacer(modifier = Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium, color = ElementTheme.colors.textPrimary)
            counterpart?.let { PersonLines(it) }
            explainer?.let { Text(text = it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary) }
        }
    }
}

/**
 * The person's name once read, over their MXID, which is always there. While the name is read its line is held empty, so nothing
 * moves when it comes.
 */
@Composable
private fun PersonLines(counterpart: Counterpart) {
    when (val name = counterpart.name) {
        is ProfileName.Name -> Text(text = name.value, style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textPrimary)
        ProfileName.Reading -> Text(text = "", style = ElementTheme.typography.fontBodyLgMedium)
        ProfileName.None -> Unit
    }
    MatrixIdText(counterpart.userId)
}

/** Breaks only after «:» and «.», never inside a part, and runs left to right in any language; read as it is written. */
@Composable
private fun MatrixIdText(userId: String) {
    Text(
        modifier = Modifier.semantics { contentDescription = userId },
        text = userId.lineBreakable().isolatedLtr(),
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

internal fun String.lineBreakable(): String = buildString {
    for (character in this@lineBreakable) {
        append(character)
        if (character == ':' || character == '.') append(ZERO_WIDTH_SPACE)
    }
}

private const val ZERO_WIDTH_SPACE = '\u200B'

@Composable
private fun BlockBanner(card: ApprovalCard, isBlocked: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            modifier = Modifier.size(24.dp),
            imageVector = if (isBlocked) CompoundIcons.CheckCircleSolid() else CompoundIcons.Block(),
            contentDescription = null,
            tint = if (isBlocked) ElementTheme.colors.iconSuccessPrimary else ElementTheme.colors.iconCriticalPrimary,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(
                    if (isBlocked) SpiralStrings.screen_approval_detail_block_blocked_title else SpiralStrings.screen_approval_detail_block_title
                ),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
            )
            card.counterpart?.let { PersonLines(it) }
            Text(
                modifier = Modifier.padding(top = 4.dp),
                text = stringResource(
                    if (isBlocked) SpiralStrings.screen_approval_detail_block_blocked_subtitle else SpiralStrings.screen_approval_detail_block_explainer
                ),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

/** The draft, or the field that changes it with its count; a decided card shows what was sent. */
@Composable
private fun Draft(card: ApprovalCard, state: ApprovalState) {
    val editing = state.editing
    val status = card.status
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp)
                // As high with Edit as without, so the draft doesn't move when it is edited
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                modifier = Modifier
                    .weight(1f)
                    // Said when the platform says it went out while the card is open
                    .semantics { liveRegion = LiveRegionMode.Polite },
                // "Message sent" over one the platform says went out, as on iOS
                text = stringResource(
                    if (card.isMessageSent) {
                        SpiralStrings.screen_approval_detail_sent_section_title
                    } else {
                        SpiralStrings.screen_approval_detail_draft_section_title
                    }
                ),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
            )
            if (editing == null && state.canEdit) {
                TextButton(
                    modifier = Modifier.testTag(TestTags.spiralApprovalEdit),
                    text = stringResource(SpiralStrings.screen_approval_detail_action_edit),
                    onClick = { state.eventSink(ApprovalEvent.BeginEdit) },
                )
            }
        }
        if (editing != null) {
            TextField(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .testTag(TestTags.spiralApprovalDraftField),
                // The title over it is drawn apart: an emptied draft says its name with its placeholder, as text, so that a screen
                // reader still reads and selects the typed words (a description would replace them)
                placeholder = stringResource(SpiralStrings.screen_approval_detail_draft_section_title),
                state = rememberSpiralTextFieldState(editing.text) { state.eventSink(ApprovalEvent.EditChanged(it)) },
                enabled = state.decision !is ApprovalDecisionState.Submitting,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 5, maxHeightInLines = 20),
            )
            Text(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                text = editing.text.length.toString(),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.End,
            )
        } else {
            Text(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                text = (status as? CardStatus.Closed)?.finalText ?: card.approval.draftBody,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textPrimary,
            )
        }
    }
}

@Composable
private fun Context(card: ApprovalCard, state: ApprovalState) {
    Column {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_approval_detail_context_section_title))
        card.room?.let { room ->
            ContextRow(stringResource(SpiralStrings.screen_approval_detail_target_room_title), roomLabelText(room))
        }
        if (!card.approval.escalationReason.isNullOrEmpty()) {
            ContextRow(stringResource(SpiralStrings.screen_approval_detail_escalation_reason_title), escalationText(card.approval.escalation))
        }
        ExpiresRow(card, state)
    }
}

@Composable
private fun escalationText(escalation: ApprovalEscalation): String = when (escalation) {
    is ApprovalEscalation.Keywords -> stringResource(escalation.cardText.res(), escalation.words)
    else -> stringResource(escalation.cardText.res())
}

@Composable
private fun BlockContext(card: ApprovalCard, request: ApprovalContext.BlockRequest, state: ApprovalState) {
    Column {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_approval_detail_context_section_title))
        val where = when (val room = card.blockRoom) {
            BlockRoom.Direct, null -> if (request.isDirect) {
                stringResource(
                    SpiralStrings.screen_approval_detail_block_room_direct
                )
            } else {
                stringResource(SpiralStrings.screen_approval_detail_block_room_group)
            }
            is BlockRoom.Named -> room.name
            BlockRoom.Group -> stringResource(SpiralStrings.screen_approval_detail_block_room_group)
        }
        ContextRow(stringResource(SpiralStrings.screen_approval_detail_block_room_title), where)
        ExpiresRow(card, state)
    }
}

/** Words only: the device's clock never closes a card. */
@Composable
private fun ExpiresRow(card: ApprovalCard, state: ApprovalState) {
    val expiresAt = card.approval.expiresAt ?: return
    if (card.status != CardStatus.Pending) return
    ContextRow(stringResource(SpiralStrings.screen_approval_detail_expires_title), relativeTime(expiresAt, state.now, RelativeTimeStyle.Full))
}

@Composable
private fun ContextRow(title: String, value: String) {
    ListItem(supportingContent = { Text(value) }) {
        Text(title)
    }
}

@Composable
private fun TextSection(title: String, text: String) {
    Column {
        ListSectionHeader(title = title)
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            text = text,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textPrimary,
        )
    }
}

/** Pinned under the list: Reject at the start, Approve at the end; stacked, Approve first, when they don't fit side by side. */
@Composable
private fun DecisionBar(state: ApprovalState, obscuredTouches: ObscuredTouchNotice) {
    val load = state.load
    val card = (load as? ApprovalLoad.Loaded)?.card
    // A card that can't be decided has no bar; one being read has it, waiting
    // A closed block request's person blocked: Done, as after a block here; while the blocks are read an approved one holds that place
    val isBlockedClosed = card?.isBlocked == true && !card.isReadingBlocks
    val isHoldingDone = card?.isReadingBlocks == true && card.approval.state == CardState.Approved
    val isShown = when {
        load is ApprovalLoad.Failed -> false
        state.decision == ApprovalDecisionState.Blocked || isBlockedClosed || isHoldingDone -> true
        card == null -> true
        else -> card.status == CardStatus.Pending
    }
    if (!isShown) return
    val submitting = (state.decision as? ApprovalDecisionState.Submitting)?.decision
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgCanvasDefault)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider()
        // Below Android 12, why a protected button did nothing: above the buttons, so that they stay under the finger as it comes
        ObscuredTouchMessage(notice = obscuredTouches, padding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp))
        val barModifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
        when {
            state.decision == ApprovalDecisionState.Blocked || isBlockedClosed -> Button(
                modifier = barModifier.testTag(TestTags.spiralApprovalDone),
                text = stringResource(CommonStrings.action_done),
                onClick = { state.eventSink(ApprovalEvent.Done) },
            )
            // Takes no tap, and isn't read: the screen's «Loading…» is
            isHoldingDone -> Button(
                modifier = barModifier.silentPlaceholder(),
                text = stringResource(CommonStrings.action_done),
                enabled = false,
                onClick = {},
            )
            state.editing != null -> DecisionButtons(
                modifier = barModifier,
                secondary = {
                    OutlinedButton(
                        modifier = Modifier.testTag(TestTags.spiralApprovalCancelEdit),
                        text = stringResource(CommonStrings.action_cancel),
                        enabled = submitting == null,
                        onClick = { state.eventSink(ApprovalEvent.CancelEdit) },
                    )
                },
                primary = {
                    Button(
                        modifier = Modifier.dropObscuredTouches(obscuredTouches).testTag(TestTags.spiralApprovalSave),
                        text = stringResource(SpiralStrings.screen_approval_detail_action_save),
                        enabled = state.canEdit && state.editing.canSave,
                        showProgress = submitting is ApprovalDecision.Edit,
                        onClick = { state.eventSink(ApprovalEvent.CommitEdit) },
                    )
                },
            )
            else -> {
                val isBlock = card?.context is ApprovalContext.BlockRequest
                val reject = @Composable {
                    OutlinedButton(
                        modifier = Modifier.dropObscuredTouches(obscuredTouches).testTag(TestTags.spiralApprovalReject),
                        text = stringResource(
                            if (isBlock) SpiralStrings.screen_approval_detail_block_action_dont_block else SpiralStrings.screen_approval_detail_action_reject
                        ),
                        enabled = state.canDecide,
                        destructive = !isBlock,
                        showProgress = submitting == ApprovalDecision.Reject,
                        onClick = { state.eventSink(ApprovalEvent.Reject) },
                    )
                }
                // A card that can only be rejected has no Approve
                if (card != null && !card.context.allowsApprove) {
                    Column(modifier = barModifier) { reject() }
                } else {
                    DecisionButtons(
                        modifier = barModifier,
                        secondary = reject,
                        primary = {
                            Button(
                                modifier = Modifier.dropObscuredTouches(obscuredTouches).testTag(TestTags.spiralApprovalApprove),
                                text = stringResource(
                                    when {
                                        isBlock -> SpiralStrings.screen_approval_detail_block_action_block
                                        else -> SpiralStrings.screen_approval_detail_action_approve
                                    }
                                ),
                                enabled = state.canApprove,
                                destructive = isBlock,
                                showProgress = submitting == ApprovalDecision.Approve,
                                onClick = { state.eventSink(ApprovalEvent.Approve) },
                            )
                        },
                    )
                }
            }
        }
    }
}

/**
 * Two buttons of the same width side by side, [secondary] at the start; when either's words don't fit in half the width, one under the
 * other with [primary] on top. Read in that order either way: the secondary first.
 */
@Composable
private fun DecisionButtons(
    secondary: @Composable () -> Unit,
    primary: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        contents = listOf(
            { Box(modifier = Modifier.semantics { traversalIndex = 0f }, propagateMinConstraints = true) { secondary() } },
            { Box(modifier = Modifier.semantics { traversalIndex = 1f }, propagateMinConstraints = true) { primary() } },
        ),
        modifier = modifier.semantics { isTraversalGroup = true },
    ) { (secondaryMeasurables, primaryMeasurables), constraints ->
        val gap = BUTTON_GAP.roundToPx()
        val secondaryButton = secondaryMeasurables.single()
        val primaryButton = primaryMeasurables.single()
        val half = (constraints.maxWidth - gap) / 2
        val fits = secondaryButton.maxIntrinsicWidth(constraints.maxHeight) <= half && primaryButton.maxIntrinsicWidth(constraints.maxHeight) <= half
        if (fits) {
            val each = Constraints.fixedWidth(half)
            val start = secondaryButton.measure(each)
            val end = primaryButton.measure(each)
            layout(constraints.maxWidth, maxOf(start.height, end.height)) {
                start.placeRelative(0, 0)
                end.placeRelative(half + gap, 0)
            }
        } else {
            val each = Constraints.fixedWidth(constraints.maxWidth)
            val top = primaryButton.measure(each)
            val bottom = secondaryButton.measure(each)
            layout(constraints.maxWidth, top.height + gap + bottom.height) {
                top.placeRelative(0, 0)
                bottom.placeRelative(0, top.height + gap)
            }
        }
    }
}

private val BUTTON_GAP = 12.dp

@Composable
private fun AlertDialog(alert: ApprovalDecisionState.Alert, eventSink: (ApprovalEvent) -> Unit) {
    val title = alert.alert.titleRes()?.let { stringResource(it) } ?: stringResource(CommonStrings.common_error)
    val message = alert.alert.messageRes()?.let { stringResource(it) } ?: stringResource(CommonStrings.error_unknown)
    when {
        // Retry sends the decision again: its tap is protected, and says inside the dialog why it did nothing
        alert.then == AfterAlert.Retry -> ObscuredTouchConfirmationDialog(
            title = title,
            content = message,
            submitText = stringResource(CommonStrings.action_retry),
            cancelText = stringResource(CommonStrings.action_cancel),
            onSubmitClick = { eventSink(ApprovalEvent.AlertConfirmed) },
            onDismiss = { eventSink(ApprovalEvent.AlertDismissed) },
        )
        else -> ErrorDialog(
            title = title,
            content = message,
            // Delivered or not, it is recorded: Done, and no Retry (W5 § 5.3)
            submitText = stringResource(if (alert.alert == ApprovalAlert.SendFailed) CommonStrings.action_done else CommonStrings.action_ok),
            onSubmit = { eventSink(ApprovalEvent.AlertConfirmed) },
            onDismiss = { eventSink(ApprovalEvent.AlertDismissed) },
        )
    }
}

/** A heading, a draft and three rows, after the delay. */
@Composable
private fun LoadingCard() {
    AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
        Column(modifier = Modifier.silentPlaceholder()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceholderBar(style = ElementTheme.typography.fontHeadingSmMedium, width = 160.dp)
                PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 200.dp)
            }
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 280.dp)
                PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 240.dp)
            }
            repeat(3) { PlaceholderListRow() }
        }
    }
}

@Composable
private fun Message(
    title: String,
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium, textAlign = TextAlign.Center)
        Text(text = message, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary, textAlign = TextAlign.Center)
        TextButton(modifier = Modifier.testTag(TestTags.spiralApprovalRetry), text = stringResource(CommonStrings.action_retry), onClick = onRetry)
    }
}

@PreviewsDayNight
@Composable
internal fun ApprovalViewPreview(@PreviewParameter(ApprovalStatePreviewParam::class) state: ApprovalState) = ElementPreview {
    ApprovalView(state = state, onBackClick = {})
}

/** Below Android 12 before anything is dropped: the reason's place is held over the buttons. */
@Preview
@Composable
internal fun ApprovalViewObscuredTouchHiddenPreview() = ElementPreview {
    ApprovalView(state = anApprovalState(), onBackClick = {}, obscuredTouches = rememberObscuredTouchNotice(previewBelowAndroid12 = true))
}

/** Below Android 12, after a touch through another app's window was dropped. */
@PreviewsDayNight
@Composable
internal fun ApprovalViewObscuredTouchPreview() = ElementPreview {
    ApprovalView(state = anApprovalState(), onBackClick = {}, obscuredTouches = rememberObscuredTouchNotice(isShown = true))
}
