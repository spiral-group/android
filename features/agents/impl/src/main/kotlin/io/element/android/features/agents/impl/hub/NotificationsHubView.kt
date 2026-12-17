/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ActivityPlaceholderRows
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.common.activityRows
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.agents.impl.common.relativeTime
import io.element.android.features.agents.impl.common.roomLabelText
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.ui.components.forMatrixIdIfOne
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** The bell (W5 § 3): what waits, the people the assistants don't answer, then every agent's activity. */
@Composable
fun NotificationsHubView(
    state: NotificationsHubState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_notifications_hub_title),
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item(key = "line") { AgentsSyncLine(line = state.line) }
            if (state.needsAction == HubNeedsAction.Failed) {
                item(key = "needs_action_failed") {
                    Message(
                        title = stringResource(SpiralStrings.screen_notifications_hub_needs_action_load_failure),
                        onRetry = { state.eventSink(NotificationsHubEvent.Retry) },
                    )
                }
            }
            if (state.isEmpty) {
                item(key = "empty") {
                    Message(
                        title = stringResource(SpiralStrings.screen_notifications_hub_empty_title),
                        message = stringResource(SpiralStrings.screen_notifications_hub_empty_subtitle),
                    )
                }
            } else {
                needsAction(state)
                visitors(state)
                activity(state)
            }
        }
    }
}

private fun LazyListScope.needsAction(state: NotificationsHubState) {
    val rows = (state.needsAction as? HubNeedsAction.Rows)?.items ?: return
    if (rows.isEmpty()) return
    item(key = "needs_action_header") {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_notifications_hub_needs_action_section), hasDivider = false)
    }
    items(rows, key = { it.key }) { row ->
        NeedsActionRowView(
            row = row,
            state = state,
            onClick = {
                when (row) {
                    is NeedsActionRow.Approval -> state.eventSink(NotificationsHubEvent.SelectApproval(row.id))
                    is NeedsActionRow.Verification -> state.eventSink(NotificationsHubEvent.SelectVerification(row.id))
                }
            },
        )
    }
}

/** As a mail row: the kind with the time beside it, the agent, the preview of up to three lines, then whom it is about. */
@Composable
private fun NeedsActionRowView(
    row: NeedsActionRow,
    state: NotificationsHubState,
    onClick: () -> Unit,
) {
    val kind = when (row) {
        is NeedsActionRow.Approval -> stringResource(SpiralStrings.screen_notifications_hub_kind_approval)
        is NeedsActionRow.Verification -> stringResource(SpiralStrings.screen_notifications_hub_kind_verification)
    }
    val (agentName, preview, detail) = when (row) {
        is NeedsActionRow.Approval -> Triple(
            row.agentName,
            row.preview,
            when (val detail = row.detail) {
                is ApprovalRowDetail.Person -> detail.nameOrId
                is ApprovalRowDetail.Room -> roomLabelText(detail.label)
                null -> null
            },
        )
        is NeedsActionRow.Verification -> Triple(null, row.requesterId, row.deviceId)
    }
    // A verification's two lines are the requester's user ID and a device ID: both laid out left to right, whatever they look like
    val linesAreIds = row is NeedsActionRow.Verification
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(TestTags.spiralHubNeedsActionRow)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                modifier = Modifier.weight(1f),
                text = kind,
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textPrimary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = relativeTime(row.createdAt, state.now),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        agentName?.let {
            Text(
                text = it,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = preview,
            style = ElementTheme.typography.fontBodyMdRegular.let { if (linesAreIds) it.forMatrixId() else it.forMatrixIdIfOne(preview) },
            color = ElementTheme.colors.textPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        detail?.takeIf { it.isNotEmpty() }?.let {
            Text(
                text = it,
                // A device ID always; a person's ID that stands in for their name
                style = ElementTheme.typography.fontBodySmRegular.let { style -> if (linesAreIds) style.forMatrixId() else style.forMatrixIdIfOne(it) },
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun LazyListScope.visitors(state: NotificationsHubState) {
    if (state.visitors.isEmpty()) return
    item(key = "visitors_header") {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_notifications_hub_visitors_section), hasDivider = false)
    }
    items(state.visitors, key = { "visitor_${it.message.id}" }) { row ->
        VisitorRowView(
            row = row,
            state = state,
            onClick = { state.eventSink(NotificationsHubEvent.SelectVisitor(row.message)) },
            onDismiss = { state.eventSink(NotificationsHubEvent.DismissVisitor(row.message)) },
        )
    }
}

/** Swiped away, or removed by a screen reader's action of the same name. */
@Composable
private fun VisitorRowView(
    row: VisitorRow,
    state: NotificationsHubState,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val swipeState = rememberSwipeToDismissBoxState()
    val dismissLabel = stringResource(SpiralStrings.action_dismiss_visitor_message)
    SwipeToDismissBox(
        state = swipeState,
        enableDismissFromStartToEnd = false,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onDismiss() },
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCriticalPrimary)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(text = dismissLabel, color = ElementTheme.colors.textOnSolidPrimary, style = ElementTheme.typography.fontBodyMdMedium)
            }
        },
    ) {
        val isCall = row.kind == VisitorMessageKind.MissedCall
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElementTheme.colors.bgCanvasDefault)
                .clickable(onClick = onClick)
                .semantics {
                    customActions = listOf(CustomAccessibilityAction(dismissLabel) {
                        onDismiss()
                        true
                    })
                }
                .testTag(TestTags.spiralHubVisitorRow)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                modifier = Modifier.size(20.dp),
                imageVector = if (isCall) CompoundIcons.VoiceCall() else CompoundIcons.Chat(),
                contentDescription = null,
                tint = if (isCall) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconSecondary,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = stringResource(row.kind.title()),
                        style = ElementTheme.typography.fontBodyMdMedium,
                        color = ElementTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = relativeTime(row.message.createdAt, state.now),
                        style = ElementTheme.typography.fontBodyXsRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
                Text(
                    text = row.visitorName,
                    style = ElementTheme.typography.fontBodyMdMedium.forMatrixIdIfOne(row.visitorName),
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val text = if (row.kind == VisitorMessageKind.Other) stringResource(SpiralStrings.screen_notifications_hub_visitor_other_body) else row.text
                text?.let {
                    Text(
                        text = it,
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                row.agentName?.let {
                    Text(
                        text = it,
                        style = ElementTheme.typography.fontBodyXsRegular,
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun VisitorMessageKind.title(): Int = when (this) {
    VisitorMessageKind.Message -> SpiralStrings.screen_notifications_hub_visitor_new_message
    VisitorMessageKind.MissedCall -> SpiralStrings.screen_notifications_hub_visitor_missed_call
    VisitorMessageKind.Other -> SpiralStrings.screen_notifications_hub_visitor_other
}

private fun LazyListScope.activity(state: NotificationsHubState) {
    when (val activity = state.activity) {
        // The read that failed brings the activity too: no placeholders under its error
        ActivityListState.Loading -> if (state.needsAction != HubNeedsAction.Failed) {
            item(key = "activity_loading") { ActivityPlaceholderRows(modifier = Modifier.loadingSemantics()) }
        }
        ActivityListState.Failed -> item(key = "activity_failed") {
            Message(
                title = stringResource(SpiralStrings.screen_notifications_hub_load_failed),
                onRetry = { state.eventSink(NotificationsHubEvent.Retry) },
            )
        }
        ActivityListState.Empty -> Unit
        is ActivityListState.Rows -> {
            if (activity.items.isNotEmpty()) {
                item(key = "activity_header") {
                    ListSectionHeader(title = stringResource(SpiralStrings.screen_notifications_hub_activity_section), hasDivider = false)
                }
            }
            activityRows(activity, state.now, onLoadMore = { state.eventSink(NotificationsHubEvent.LoadMore) })
        }
    }
}

@Composable
private fun Message(
    title: String,
    message: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium, textAlign = TextAlign.Center)
        message?.let {
            Text(text = it, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary, textAlign = TextAlign.Center)
        }
        onRetry?.let { TextButton(text = stringResource(CommonStrings.action_retry), onClick = it) }
    }
}

@PreviewsDayNight
@Composable
internal fun NotificationsHubViewPreview(@PreviewParameter(NotificationsHubStatePreviewParam::class) state: NotificationsHubState) = ElementPreview {
    NotificationsHubView(state = state, onBackClick = {})
}
