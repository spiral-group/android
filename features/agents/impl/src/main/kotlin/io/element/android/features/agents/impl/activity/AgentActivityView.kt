/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.activity

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ActivityPlaceholderRows
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.common.activityRows
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/** An agent's activity (W5 § 8): the filter in the bar, then the rows, newest first. */
@Composable
fun AgentActivityView(
    state: AgentActivityState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_agent_activity_title),
                navigationIcon = { BackButton(onClick = onBackClick) },
                actions = { FilterMenu(state) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item(key = "line") { AgentsSyncLine(line = state.line) }
            when (val list = state.list) {
                ActivityListState.Loading -> item(key = "loading") {
                    ActivityPlaceholderRows(modifier = Modifier.loadingSemantics(), count = PLACEHOLDER_ROWS)
                }
                ActivityListState.Failed -> item(key = "failed") {
                    Message(
                        title = stringResource(SpiralStrings.screen_agent_activity_load_failed),
                        onRetry = { state.eventSink(AgentActivityEvent.Retry) },
                    )
                }
                ActivityListState.Empty -> item(key = "empty") {
                    val (title, subtitle) = state.filter.emptyTexts()
                    Message(title = stringResource(title), message = stringResource(subtitle))
                }
                is ActivityListState.Rows -> activityRows(
                    rows = list,
                    now = state.now,
                    onLoadMore = { state.eventSink(AgentActivityEvent.LoadMore) },
                    onSelect = { state.eventSink(AgentActivityEvent.SelectItem(it)) },
                )
            }
        }
    }
}

@Composable
private fun FilterMenu(state: AgentActivityState) {
    var isShown by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isShown = true }) {
            Icon(
                imageVector = CompoundIcons.Filter(),
                contentDescription = stringResource(SpiralStrings.screen_agent_activity_filter_menu_title),
            )
        }
        DropdownMenu(expanded = isShown, onDismissRequest = { isShown = false }) {
            ActivityFilter.entries.forEach { filter ->
                DropdownMenuItem(
                    onClick = {
                        isShown = false
                        state.eventSink(AgentActivityEvent.SelectFilter(filter))
                    },
                    text = { Text(stringResource(filter.label())) },
                    trailingIcon = if (filter == state.filter) {
                        { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                    } else {
                        null
                    },
                )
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

@StringRes
private fun ActivityFilter.label(): Int = when (this) {
    ActivityFilter.All -> SpiralStrings.screen_agent_activity_filter_all
    ActivityFilter.PendingConsent -> SpiralStrings.screen_agent_activity_filter_pending_consent
    ActivityFilter.Executed -> SpiralStrings.screen_agent_activity_filter_executed
    ActivityFilter.Failed -> SpiralStrings.screen_agent_activity_filter_failed
}

private fun ActivityFilter.emptyTexts(): Pair<Int, Int> = when (this) {
    ActivityFilter.All -> SpiralStrings.screen_agent_activity_empty_title to SpiralStrings.screen_agent_activity_empty_subtitle
    ActivityFilter.PendingConsent -> SpiralStrings.screen_agent_activity_empty_pending_title to SpiralStrings.screen_agent_activity_empty_pending_subtitle
    ActivityFilter.Executed,
    ActivityFilter.Failed -> SpiralStrings.screen_agent_activity_empty_filtered_title to SpiralStrings.screen_agent_activity_empty_filtered_subtitle
}

/** As iOS: five rows stand for the first page. */
private const val PLACEHOLDER_ROWS = 5

@PreviewsDayNight
@Composable
internal fun AgentActivityViewPreview(@PreviewParameter(AgentActivityStatePreviewParam::class) state: AgentActivityState) = ElementPreview {
    AgentActivityView(state = state, onBackClick = {})
}
