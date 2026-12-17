/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.blocked

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.common.PlaceholderBar
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** Whom the agent ignores (W5 § 4.7): a row each, with Unblock, asked about first. */
@Composable
fun AgentBlockedView(
    state: AgentBlockedState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_agent_detail_blocked),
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
            when (val list = state.list) {
                BlockedListState.Loading -> item(key = "loading") { LoadingRows() }
                BlockedListState.Failed -> item(key = "failed") {
                    Message(
                        title = stringResource(SpiralStrings.screen_agent_blocked_load_failure),
                        onRetry = { state.eventSink(AgentBlockedEvent.Retry) },
                    )
                }
                BlockedListState.Empty -> item(key = "empty") {
                    Message(
                        title = stringResource(SpiralStrings.screen_agent_blocked_empty),
                        message = stringResource(SpiralStrings.screen_agent_blocked_footer),
                    )
                }
                is BlockedListState.Rows -> rows(state, list)
            }
        }
    }
    state.confirming?.let { contact ->
        ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_alert_title, contact.name(), state.agentName),
            content = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_alert_message, state.agentName),
            submitText = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_action),
            onSubmitClick = { state.eventSink(AgentBlockedEvent.Confirm) },
            onDismiss = { state.eventSink(AgentBlockedEvent.Cancel) },
        )
    }
}

private fun LazyListScope.rows(state: AgentBlockedState, list: BlockedListState.Rows) {
    items(list.items, key = { it.contactId }) { contact ->
        BlockedRow(
            contact = contact,
            isUnblocking = state.unblocking == contact.contactId,
            canUnblock = state.unblocking == null,
            onUnblock = { state.eventSink(AgentBlockedEvent.Unblock(contact)) },
        )
    }
    when (list.more) {
        LoadMore.None -> Unit
        LoadMore.Ready -> item(key = "more") {
            // The end came into view
            LaunchedEffect(Unit) { state.eventSink(AgentBlockedEvent.LoadMore) }
            MoreRow()
        }
        LoadMore.Loading -> item(key = "more") { MoreRow() }
        LoadMore.Failed -> item(key = "more") {
            ListItem(
                trailingContent = ListItemContent.Custom {
                    TextButton(text = stringResource(CommonStrings.action_retry), onClick = { state.eventSink(AgentBlockedEvent.LoadMore) })
                },
            ) {
                Text(text = stringResource(CommonStrings.error_unknown), color = ElementTheme.colors.textSecondary)
            }
        }
    }
    item(key = "footer") { ListSupportingText(text = stringResource(SpiralStrings.screen_agent_blocked_footer)) }
}

@Composable
private fun BlockedRow(
    contact: BlockedContact,
    isUnblocking: Boolean,
    canUnblock: Boolean,
    onUnblock: () -> Unit,
) {
    ListItem(
        modifier = Modifier.testTag(TestTags.spiralAgentBlockedRow),
        // The id under a name, so two people of one name are told apart
        supportingContent = contact.displayName?.let { { Text(contact.contactId) } },
        trailingContent = ListItemContent.Custom {
            Box(contentAlignment = Alignment.Center) {
                if (isUnblocking) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                } else {
                    TextButton(
                        text = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_action),
                        enabled = canUnblock,
                        onClick = onUnblock,
                    )
                }
            }
        },
    ) {
        Text(contact.name())
    }
}

private fun BlockedContact.name(): String = displayName ?: contactId

@Composable
private fun MoreRow() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp))
    }
}

/** As many placeholder rows as a short list, a name and an id each. */
@Composable
private fun LoadingRows() {
    AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
        Column {
            repeat(PLACEHOLDER_ROWS) {
                ListItem(
                    supportingContent = { PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 180.dp) },
                ) {
                    PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 120.dp)
                }
            }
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
            .padding(horizontal = 24.dp, vertical = 48.dp),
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

private const val PLACEHOLDER_ROWS = 3

@PreviewsDayNight
@Composable
internal fun AgentBlockedViewPreview(@PreviewParameter(AgentBlockedStatePreviewParam::class) state: AgentBlockedState) = ElementPreview {
    AgentBlockedView(state = state, onBackClick = {})
}
