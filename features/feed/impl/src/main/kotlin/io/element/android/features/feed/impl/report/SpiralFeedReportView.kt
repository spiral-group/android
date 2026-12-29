/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.impl.components.currentLocale
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import java.time.ZoneId
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * A report (W12 § 6.9): the severe reasons first, with what they do at once; the others; an optional detail for the moderator only.
 * While it is on its way the page can't be left; the receipt replaces the form; a refusal keeps it.
 */
@Composable
fun SpiralFeedReportView(
    state: FeedReportState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Can't leave while sending: Back waits for the answer
    BackHandler(enabled = state.isSending) {}
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(state.subject.title),
                navigationIcon = { if (state.receipt == null) BackButton(onClick = onClose, enabled = !state.isSending) },
                actions = {
                    if (state.receipt != null) {
                        TextButton(text = stringResource(CommonStrings.action_done), onClick = onClose)
                    } else {
                        val sending = stringResource(SpiralStrings.screen_feed_report_sending)
                        TextButton(
                            text = stringResource(SpiralStrings.screen_feed_report_send),
                            onClick = { state.eventSink(FeedReportEvent.Send) },
                            enabled = state.canSend,
                            showProgress = state.isSending,
                            modifier = Modifier
                                .testTag(TestTags.spiralFeedReportSend)
                                .semantics { if (state.isSending) stateDescription = sending },
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            val receipt = state.receipt
            if (receipt != null) {
                Receipt(isExisting = receipt.isExisting, deadline = receipt.deadline)
            } else {
                Form(state)
            }
        }
    }
    Dialog(state = state, onClose = onClose)
}

@Composable
private fun Form(state: FeedReportState) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_feed_report_severe_header), hasDivider = false)
        SEVERE.forEach { ReasonRow(reason = it, state = state) }
        // A person is never held by reports: no footer for them
        if (state.subject !is FeedReportSubject.Author) Footer(SpiralStrings.screen_feed_report_severe_footer)
        ListSectionHeader(title = stringResource(SpiralStrings.screen_feed_report_other_header), hasDivider = false)
        OTHERS.forEach { ReasonRow(reason = it, state = state) }
        val count = state.detail.codePointCount(0, state.detail.length)
        TextField(
            state = rememberSpiralTextFieldState(state.detail) { state.eventSink(FeedReportEvent.DetailChanged(it)) },
            placeholder = stringResource(SpiralStrings.screen_feed_report_detail_placeholder),
            supportingText = if (count >= FeedReportPresenter.DETAIL_COUNTER_FROM) "$count / ${FeedReportPresenter.DETAIL_MAX}" else null,
            enabled = !state.isSending,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(TestTags.spiralFeedReportDetail),
        )
        Footer(SpiralStrings.screen_feed_report_detail_footer)
    }
}

@Composable
private fun ReasonRow(reason: FeedReportReason, state: FeedReportState) {
    val description = reason.description
    ListItem(
        supportingContent = description?.let { { Text(stringResource(it)) } },
        trailingContent = ListItemContent.RadioButton(selected = state.reason == reason),
        enabled = !state.isSending,
        onClick = { state.eventSink(FeedReportEvent.SelectReason(reason)) },
        modifier = Modifier.testTag(TestTags.spiralFeedReportReason),
    ) {
        Text(stringResource(reason.title))
    }
}

@Composable
private fun Footer(text: Int) {
    Text(
        text = stringResource(text),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun Receipt(isExisting: Boolean, deadline: Instant) {
    val at = deadline.formatted(currentLocale())
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(ElementTheme.colors.bgSuccessSubtle, RoundedCornerShape(SpiralRadius.block)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = CompoundIcons.CheckCircle(), contentDescription = null, tint = ElementTheme.colors.iconSuccessPrimary)
        }
        Text(
            text = stringResource(if (isExisting) SpiralStrings.screen_feed_report_existing_title else SpiralStrings.screen_feed_report_sent_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        )
        Text(
            text = stringResource(if (isExisting) SpiralStrings.screen_feed_report_existing_message else SpiralStrings.screen_feed_report_sent_message, at),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Dialog(state: FeedReportState, onClose: () -> Unit) {
    val dismiss = { state.eventSink(FeedReportEvent.DismissDialog) }
    when (val dialog = state.dialog) {
        null -> Unit
        is FeedReportDialog.RateLimited -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_feed_report_rate_limited_title),
            content = dialog.hours?.let { pluralStringResource(SpiralPlurals.screen_feed_report_rate_limited_message_hours, it, it) }
                ?: stringResource(SpiralStrings.screen_feed_report_rate_limited_message),
            onSubmit = dismiss,
        )
        FeedReportDialog.Suspended -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_feed_report_suspended_title),
            content = stringResource(SpiralStrings.screen_feed_report_suspended_message),
            onSubmit = dismiss,
        )
        // What was reported is gone: OK closes the page
        FeedReportDialog.NotAvailable -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_feed_report_not_available_title),
            content = stringResource(SpiralStrings.screen_feed_report_not_available_message),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = {
                dismiss()
                onClose()
            },
        )
        is FeedReportDialog.Failed -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_feed_report_failed_title),
            content = stringResource(dialog.message),
            onSubmit = dismiss,
        )
    }
}

/** The severe reasons, which hold a post or a comment at once (W12 § 6.9), in this order. */
private val SEVERE = listOf(FeedReportReason.ChildSafety, FeedReportReason.ThreatToLife, FeedReportReason.PrivateInformation)

/** The other ten, in this order. */
private val OTHERS = listOf(
    FeedReportReason.Illegal,
    FeedReportReason.RegulatedGoods,
    FeedReportReason.SexualContent,
    FeedReportReason.Harassment,
    FeedReportReason.Hate,
    FeedReportReason.Violence,
    FeedReportReason.Impersonation,
    FeedReportReason.Spam,
    FeedReportReason.Malware,
    FeedReportReason.Other,
)

private val FeedReportSubject.title: Int
    get() = when (this) {
        is FeedReportSubject.Post -> SpiralStrings.screen_feed_report_post_title
        is FeedReportSubject.Comment -> SpiralStrings.screen_feed_report_comment_title
        is FeedReportSubject.Author -> SpiralStrings.screen_feed_report_author_title
    }

private val FeedReportReason.title: Int
    get() = when (this) {
        FeedReportReason.ChildSafety -> SpiralStrings.screen_feed_report_reason_child_safety
        FeedReportReason.ThreatToLife -> SpiralStrings.screen_feed_report_reason_threat_to_life
        FeedReportReason.PrivateInformation -> SpiralStrings.screen_feed_report_reason_private_information
        FeedReportReason.Illegal -> SpiralStrings.screen_feed_report_reason_illegal
        FeedReportReason.RegulatedGoods -> SpiralStrings.screen_feed_report_reason_regulated_goods
        FeedReportReason.SexualContent -> SpiralStrings.screen_feed_report_reason_sexual_content
        FeedReportReason.Harassment -> SpiralStrings.screen_feed_report_reason_harassment
        FeedReportReason.Hate -> SpiralStrings.screen_feed_report_reason_hate
        FeedReportReason.Violence -> SpiralStrings.screen_feed_report_reason_violence
        FeedReportReason.Impersonation -> SpiralStrings.screen_feed_report_reason_impersonation
        FeedReportReason.Spam -> SpiralStrings.screen_feed_report_reason_spam
        FeedReportReason.Malware -> SpiralStrings.screen_feed_report_reason_malware
        FeedReportReason.Other -> SpiralStrings.screen_feed_report_reason_other
    }

private val FeedReportReason.description: Int?
    get() = when (this) {
        FeedReportReason.ChildSafety -> SpiralStrings.screen_feed_report_reason_child_safety_description
        FeedReportReason.ThreatToLife -> SpiralStrings.screen_feed_report_reason_threat_to_life_description
        FeedReportReason.PrivateInformation -> SpiralStrings.screen_feed_report_reason_private_information_description
        else -> null
    }

/** A date, medium, and a short time, in the person's zone (W12 § 6.8). */
private fun Instant.formatted(locale: Locale): String = MonthCase.ofLocalized(FormatStyle.MEDIUM, FormatStyle.SHORT, locale)
    .withZone(ZoneId.systemDefault())
    .format(toJavaInstant())

@PreviewsDayNight
@Composable
internal fun SpiralFeedReportViewPreview(@PreviewParameter(FeedReportStatePreviewParam::class) state: FeedReportState) = ElementPreview {
    SpiralFeedReportView(state = state, onClose = {})
}
