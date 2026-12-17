/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.AgentCardRow
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.common.PlaceholderBar
import io.element.android.features.agents.impl.common.PlaceholderCircle
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabReselectionEffect
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.designsystem.atomic.atoms.CounterAtom
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** The root of the Agents tab (W5 § 2): the person's agents, the bell with what waits for them. No floating button (AD21). */
@Composable
fun AgentsTabView(
    state: AgentsTabState,
    scope: HomeTabScope,
    onAgentClick: (AgentCard) -> Unit,
    onBellClick: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    HomeTabReselectionEffect(scope) { listState.animateScrollToItem(0) }
    HomeTabPage(
        title = stringResource(SpiralStrings.screen_agent_spaces_title),
        scope = scope,
        modifier = modifier,
        actions = { Bell(count = state.pendingCount, onClick = onBellClick) },
    ) { contentPadding ->
        Column(modifier = Modifier.fillMaxSize()) {
            AgentsSyncLine(line = state.line)
            Box(modifier = Modifier.weight(1f)) {
                when (val content = state.content) {
                    AgentsTabContent.Loading -> AfterPlaceholderDelay {
                        LoadingRows(contentPadding = contentPadding)
                    }
                    AgentsTabContent.Provisioning -> Provisioning(contentPadding = contentPadding)
                    AgentsTabContent.Failure -> Failure(
                        contentPadding = contentPadding,
                        onRetry = { state.eventSink(AgentsTabEvent.Retry) },
                    )
                    is AgentsTabContent.Loaded -> LazyColumn(
                        state = listState,
                        contentPadding = contentPadding,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(content.rows, key = { it.key }) { row ->
                            when (row) {
                                is AgentsTabRow.Agent -> AgentCardRow(
                                    card = row.card,
                                    onClick = { onAgentClick(row.card) },
                                    modifier = Modifier.testTag(TestTags.spiralAgentsRow),
                                )
                                AgentsTabRow.AssistantPending -> PendingRow(onClick = { state.eventSink(AgentsTabEvent.Retry) })
                                is AgentsTabRow.SpaceFailed -> SpaceFailedRow(onClick = { state.eventSink(AgentsTabEvent.Retry) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The bell and, while something waits, its count. Never a 0, and nothing before the first read. */
@Composable
private fun Bell(count: Int?, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(TestTags.spiralAgentsBell)) {
        Box {
            Icon(
                imageVector = CompoundIcons.Notifications(),
                contentDescription = stringResource(SpiralStrings.screen_notifications_hub_title),
            )
            if (count != null && count > 0) {
                CounterAtom(
                    count = count,
                    isCritical = true,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 8.dp, y = (-6).dp),
                )
            }
        }
    }
}

/** Three rows at the size of an agent's, as the spaces are read. */
@Composable
private fun LoadingRows(contentPadding: PaddingValues) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .loadingSemantics()
    ) {
        repeat(3) { AgentCardPlaceholder() }
    }
}

@Composable
private fun AgentCardPlaceholder() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceholderCircle(size = AvatarSize.RoomListItem.dp)
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            PlaceholderBar(style = ElementTheme.typography.fontBodyLgMedium, width = 140.dp)
            PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 180.dp)
            PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 64.dp)
            PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 110.dp)
        }
    }
}

/** A row that reads again when tapped, with [leading] where an agent's avatar goes. */
@Composable
private fun RetryRow(
    title: String,
    isError: Boolean,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(AvatarSize.RoomListItem.dp)
                .background(ElementTheme.colors.bgSubtleSecondary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            leading()
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = ElementTheme.typography.fontBodyLgMedium,
                color = if (isError) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
            )
            Text(
                text = stringResource(SpiralStrings.screen_agent_spaces_section_retry),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun PendingRow(onClick: () -> Unit) {
    RetryRow(
        title = stringResource(SpiralStrings.screen_agent_spaces_assistant_pending),
        isError = false,
        onClick = onClick,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun SpaceFailedRow(onClick: () -> Unit) {
    RetryRow(
        title = stringResource(SpiralStrings.screen_agent_space_error_title),
        isError = true,
        onClick = onClick,
    ) {
        Icon(
            imageVector = CompoundIcons.ErrorSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconCriticalPrimary,
        )
    }
}

@Composable
private fun Provisioning(contentPadding: PaddingValues) {
    CenteredColumn(contentPadding = contentPadding) {
        CircularProgressIndicator(modifier = Modifier.size(40.dp))
        Text(
            text = stringResource(SpiralStrings.screen_agent_spaces_provisioning_title),
            style = ElementTheme.typography.fontHeadingMdBold,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(SpiralStrings.screen_agent_spaces_provisioning_subtitle),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Failure(contentPadding: PaddingValues, onRetry: () -> Unit) {
    CenteredColumn(contentPadding = contentPadding) {
        Text(
            text = stringResource(SpiralStrings.screen_agent_spaces_error_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Button(
            text = stringResource(CommonStrings.action_retry),
            onClick = onRetry,
            modifier = Modifier.testTag(TestTags.spiralAgentsRetry),
        )
    }
}

/** Centred in what is left, and scrolled when the font doesn't leave enough. */
@Composable
private fun CenteredColumn(contentPadding: PaddingValues, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        content()
    }
}

@PreviewsDayNight
@Composable
internal fun AgentsTabViewPreview(@PreviewParameter(AgentsTabStatePreviewParam::class) state: AgentsTabState) = ElementPreview {
    val padding = lazyColumnContentPadding
    AgentsTabView(
        state = state,
        scope = object : HomeTabScope {
            override val bottomBarPadding: PaddingValues = padding
            override val reselections: Flow<Unit> = emptyFlow()
            override fun open(route: HomeRoute) = Unit
        },
        onAgentClick = {},
        onBellClick = {},
    )
}
