/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.common.PlaceholderBar
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.agents.impl.common.silentPlaceholder
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.rules.LimitPause
import io.element.android.libraries.agents.api.rules.LimitRow
import io.element.android.libraries.agents.api.rules.LimitStatus
import io.element.android.libraries.agents.api.rules.PastWeek
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import java.time.ZoneId
import kotlin.time.Instant

/**
 * The agent's AI use against its limit (W5 § 4.6): the period's card, what still works at the limit, where the use went and the past
 * weeks. No money: the limit is the platform's cost cap.
 */
@Composable
fun AgentUsageView(
    state: AgentUsageState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_agent_usage_title),
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            AgentsSyncLine(line = state.line)
            when (val usage = state.usage) {
                is AsyncData.Success -> Loaded(usage.data, now = state.now, zone = zone)
                is AsyncData.Failure -> Failure(onRetry = { state.eventSink(AgentUsageEvent.Retry) })
                is AsyncData.Loading, AsyncData.Uninitialized -> Loading()
            }
        }
    }
}

@Composable
private fun Loaded(usagePage: UsagePage, now: Instant, zone: ZoneId) {
    val (usage, page) = usagePage
    val isReached = page.status == LimitStatus.Reached
    WeekCard(usagePage = usagePage, now = now, zone = zone)
    // At the limit the "what still works" section says it
    if (!isReached) ListSupportingText(text = stringResource(SpiralStrings.screen_agent_usage_footer))
    if (isReached) {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_usage_works_section))
        WorksRow(
            icon = CompoundIcons.Chat(),
            title = stringResource(SpiralStrings.screen_agent_usage_works_chats_title),
            detail = stringResource(SpiralStrings.screen_agent_usage_works_chats_detail),
        )
        WorksRow(
            icon = CompoundIcons.Pause(),
            title = stringResource(SpiralStrings.screen_agent_usage_works_ai_paused_title),
            detail = stringResource(SpiralStrings.screen_agent_usage_works_ai_paused_detail, UsageWording.until(usage.resetsAt, now, zone).string()),
        )
    }
    if (page.rows.isNotEmpty()) {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_usage_categories_section))
        page.rows.forEach { CategoryRow(row = it, now = now, zone = zone) }
        // Only while a pause is the news
        if (page.rows.any { it.pause is LimitPause.Active }) {
            ListSupportingText(text = stringResource(SpiralStrings.screen_agent_usage_paused_footer))
        }
    }
    if (usage.period == UsagePeriod.Week && page.pastWeeks.isNotEmpty()) {
        PastWeeks(weeks = page.pastWeeks)
    }
}

@Composable
private fun WeekCard(usagePage: UsagePage, now: Instant, zone: ZoneId) {
    val (usage, page) = usagePage
    val isWeek = usage.period == UsagePeriod.Week
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .semantics(mergeDescendants = true) {}
            .testTag(TestTags.spiralAgentUsageCard),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = UsageWording.caption(page, usage.period).string(),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
        )
        if (page.status == LimitStatus.Reached) {
            Text(
                text = stringResource(if (isWeek) SpiralStrings.screen_agent_usage_limit_used_up_this_week else SpiralStrings.screen_agent_usage_limit_used_up),
                style = ElementTheme.typography.fontHeadingMdBold,
            )
        } else {
            Column {
                Text(text = formatPercent(usage.usedPercent), style = ElementTheme.typography.fontHeadingXlBold)
                Text(
                    text = stringResource(if (isWeek) SpiralStrings.screen_agent_usage_of_weekly_limit else SpiralStrings.screen_agent_usage_of_limit),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
        LimitBar(percent = usage.usedPercent, height = 8.dp)
        Text(
            text = if (page.status == LimitStatus.Reached) {
                UsageWording.aiBackLine(usage.resetsAt, now, zone).string()
            } else {
                UsageWording.resetLine(usage.resetsAt, now, zone).string()
            },
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
        val status = page.status
        if (status is LimitStatus.Near) {
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = CompoundIcons.Info(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    // As large as the text beside it, and on its first line, whatever the font size
                    modifier = Modifier
                        .padding(top = 2.sp.toDp())
                        .size(16.sp.toDp()),
                )
                Text(text = UsageWording.nearLine(status, usage.period).string(), style = ElementTheme.typography.fontBodyMdRegular)
            }
        }
    }
}

@Composable
private fun WorksRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String) {
    ListItem(
        leadingContent = ListItemContent.Icon(IconSource.Vector(icon)),
        supportingContent = { Text(detail) },
    ) {
        Text(title)
    }
}

/** A category's name and share over a small bar; a paused one has a grey bar and its pause under it, grey without the icon once the whole limit ran out. */
@Composable
private fun CategoryRow(row: LimitRow, now: Instant, zone: ZoneId) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(UsageWording.categoryName(row.category)),
                style = ElementTheme.typography.fontBodyLgRegular,
                modifier = Modifier.weight(1f)
            )
            Text(text = formatPercent(row.usedPercent), style = ElementTheme.typography.fontBodyLgRegular, color = ElementTheme.colors.textSecondary)
        }
        LimitBar(percent = row.usedPercent, height = 4.dp, isPaused = row.pause is LimitPause.Active)
        row.pause?.let { pause ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pause is LimitPause.Active) {
                    Icon(
                        imageVector = CompoundIcons.Pause(),
                        contentDescription = null,
                        tint = ElementTheme.colors.iconSecondary,
                        modifier = Modifier.size(16.sp.toDp())
                    )
                }
                Text(
                    text = UsageWording.pauseLine(pause.pause, now, zone).string(),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun PastWeeks(weeks: ImmutableList<PastWeek>) {
    ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_usage_past_weeks_section))
    weeks.forEach { week ->
        ListItem(
            supportingContent = week.usedUpOn?.let { day -> { Text(UsageWording.weekUsedUp(day).string()) } },
            trailingContent = ListItemContent.Text(formatPercent(week.usedPercent)),
        ) {
            Text(UsageText.Alone(UsageArg.Days(week.firstDay, week.lastDay)).string())
        }
    }
}

/** A share as a filled capsule; any use shows at least a dot. The share itself is in the text. */
@Composable
private fun LimitBar(percent: Double, height: Dp, isPaused: Boolean = false) {
    val track = if (ElementTheme.isLightTheme) ElementTheme.colors.bgActionTertiarySelected else ElementTheme.colors.bgSubtlePrimary
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(track, CircleShape),
    ) {
        val fraction = (percent.coerceIn(0.0, 100.0) / 100).toFloat()
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .width(maxOf(height, maxWidth * fraction))
                    .height(height)
                    .background(if (isPaused) ElementTheme.colors.iconTertiary else ElementTheme.colors.iconAccentPrimary, CircleShape),
            )
        }
    }
}

/** The card and three past weeks, at their final sizes, after the placeholder delay; one «Loading…» for a screen reader. */
@Composable
private fun Loading() {
    AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
        Column {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlaceholderBar(style = ElementTheme.typography.fontBodySmRegular, width = 140.dp)
                Column {
                    PlaceholderBar(style = ElementTheme.typography.fontHeadingXlBold, width = 72.dp)
                    PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 150.dp)
                }
                LimitBar(percent = 0.0, height = 8.dp)
                PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 200.dp)
            }
            ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_usage_past_weeks_section), modifier = Modifier.silentPlaceholder())
            repeat(PLACEHOLDER_WEEKS) {
                ListItem(trailingContent = ListItemContent.Custom { PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 32.dp) }) {
                    PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 120.dp)
                }
            }
        }
    }
}

@Composable
private fun Failure(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_agent_usage_load_failure),
            style = ElementTheme.typography.fontHeadingSmMedium,
            textAlign = TextAlign.Center
        )
        TextButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
    }
}

private const val PLACEHOLDER_WEEKS = 3

@PreviewsDayNight
@Composable
internal fun AgentUsageViewPreview(@PreviewParameter(AgentUsageStatePreviewParam::class) state: AgentUsageState) = ElementPreview {
    // Fixed, so a preview reads the same on any machine
    AgentUsageView(state = state, onBackClick = {}, zone = ZoneId.of("Europe/Kyiv"))
}
