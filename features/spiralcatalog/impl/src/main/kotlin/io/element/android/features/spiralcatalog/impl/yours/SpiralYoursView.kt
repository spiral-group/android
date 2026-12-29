/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * «Yours» (I7 § 1.5, iOS `InteractivePostCatalogYoursView`): «Describe a new one» on top of the person's threads, or at the bottom of why
 * there are none. A row is the draft's title or the quoted room, then «“room” · when» or the last word.
 *
 * @param state what the presenter shows.
 * @param roomName the room the catalogue is over, where a thread's post is published.
 * @param agents the person's agents to start a new one with, while the choice shows.
 * @param onPickAgent the agent the new one is started with.
 * @param onDismissAgents the choice of agents closed with none picked.
 * @param onBack back to the catalogue.
 * @param modifier the screen's modifier.
 * @param now the clock the rows' times are told against.
 */
@Composable
fun SpiralYoursView(
    state: SpiralYoursState,
    roomName: String,
    agents: ImmutableList<AgentCard>?,
    onPickAgent: (AgentCard) -> Unit,
    onDismissAgents: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
) {
    val describeNew = { state.eventSink(SpiralYoursEvent.DescribeNew) }
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding()) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(SpiralStrings.screen_interactive_catalog_mine),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val content = state.content) {
                YoursContent.Loading -> Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize().padding(horizontal = SCREEN_MARGIN).padding(top = 12.dp),
                ) {
                    DescribeNewButton(describeNew)
                    Placeholders()
                }
                // The rows touch, as one card
                is YoursContent.Threads -> LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = SCREEN_MARGIN)) {
                    item(key = "new") { DescribeNewButton(describeNew, Modifier.padding(vertical = 12.dp)) }
                    itemsIndexed(content.threads, key = { _, thread -> "${thread.dmRoomId.value}/${thread.threadId.value}" }) { index, thread ->
                        ThreadRow(
                            thread = thread,
                            now = now,
                            isFirst = index == 0,
                            isLast = index == content.threads.lastIndex,
                            onClick = { state.eventSink(SpiralYoursEvent.Open(thread)) },
                        )
                    }
                    item(key = "footer") {
                        Text(
                            text = stringResource(SpiralStrings.screen_interactive_catalog_mine_footer, roomName),
                            style = ElementTheme.typography.fontBodySmRegular,
                            color = ElementTheme.colors.textSecondary,
                            modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
                        )
                    }
                }
                YoursContent.Empty -> Message(
                    title = stringResource(SpiralStrings.screen_interactive_catalog_empty_title),
                    hint = stringResource(SpiralStrings.screen_interactive_catalog_empty_hint),
                    action = null,
                    describeNew = describeNew,
                )
                YoursContent.Failed -> Message(
                    title = stringResource(SpiralStrings.screen_interactive_catalog_mine_error),
                    hint = null,
                    action = { Button(text = stringResource(CommonStrings.action_retry), onClick = { state.eventSink(SpiralYoursEvent.Retry) }) },
                    describeNew = describeNew,
                )
            }
        }
    }
    if (agents != null) AgentChoice(agents, onPick = onPickAgent, onDismiss = onDismissAgents)
    // «Starting chat…» as over the room (I6 § 2.1): the room's own sits under the catalogue
    if (state.isStarting) ProgressDialog(text = stringResource(CommonStrings.common_starting_chat))
}

@Composable
private fun DescribeNewButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        text = stringResource(SpiralStrings.screen_interactive_catalog_new),
        leadingIcon = IconSource.Vector(CompoundIcons.Edit()),
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Four placeholder rows at the size of the rows they stand for, shown after a quarter of a second so that a quick read never flickers;
 * the card's place is held from the start, so nothing moves when they show.
 */
@Composable
private fun Placeholders() {
    var isShown by remember { mutableStateOf(false) }
    val isPreview = LocalInspectionMode.current
    LaunchedEffect(Unit) {
        if (!isPreview) delay(PLACEHOLDERS_AFTER)
        isShown = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (isShown) 1f else 0f)
            .clip(RoundedCornerShape(SpiralRadius.listCard))
            .background(ElementTheme.colors.bgSubtleSecondary)
            .semantics { contentDescription = loading },
    ) {
        repeat(PLACEHOLDER_ROWS) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = ROW_HEIGHT).padding(horizontal = 12.dp)) {
                Box(Modifier.size(24.dp).background(ElementTheme.colors.bgSubtlePrimary, RoundedCornerShape(SpiralRadius.thumbnail)))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 12.dp)) {
                    Box(Modifier.width(160.dp).heightIn(min = 14.dp).background(ElementTheme.colors.bgSubtlePrimary, LINE))
                    Box(Modifier.width(110.dp).heightIn(min = 10.dp).background(ElementTheme.colors.bgSubtlePrimary, LINE))
                }
            }
        }
    }
}

@Composable
private fun ThreadRow(thread: SpiralYoursThread, now: Long, isFirst: Boolean, isLast: Boolean, onClick: () -> Unit) {
    val quotedRoom = stringResource(SpiralStrings.screen_interactive_catalog_room_name_quoted, thread.madeForRoom)
    val corner = SpiralRadius.listCard
    val shape = RoundedCornerShape(
        topStart = if (isFirst) corner else 0.dp,
        topEnd = if (isFirst) corner else 0.dp,
        bottomStart = if (isLast) corner else 0.dp,
        bottomEnd = if (isLast) corner else 0.dp,
    )
    Column(Modifier.clip(shape).background(ElementTheme.colors.bgSubtleSecondary)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = ROW_HEIGHT)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Icon(imageVector = CompoundIcons.Extensions(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = thread.title ?: quotedRoom,
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = description(thread, quotedRoom, now, separator = stringResource(SpiralStrings.common_call_length_separator)),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Compound's chevron mirrors itself in a right-to-left language (autoMirrored)
            Icon(
                imageVector = CompoundIcons.ChevronRight(),
                contentDescription = null,
                tint = ElementTheme.colors.iconQuaternary,
                modifier = Modifier.size(16.dp),
            )
        }
        if (!isLast) HorizontalDivider(modifier = Modifier.padding(start = 46.dp))
    }
}

/** «“Група” · 44 minutes ago», or the last word when it was no draft (iOS `InteractivePostThreadRow.description`). */
private fun description(thread: SpiralYoursThread, quotedRoom: String, now: Long, separator: String): String {
    val time = DateUtils.getRelativeTimeSpanString(thread.lastActivity, now, DateUtils.MINUTE_IN_MILLIS).toString()
    return when {
        thread.title != null -> quotedRoom + separator + time
        thread.lastMessage.isNullOrEmpty() -> time
        else -> thread.lastMessage + separator + time
    }
}

/** Why there is nothing to show; «Describe a new one» stays at the bottom, where a thumb is: a list that can't be read is no reason to lose it. */
@Composable
private fun Message(title: String, hint: String?, describeNew: () -> Unit, action: (@Composable () -> Unit)?) {
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = SCREEN_MARGIN),
        ) {
            Icon(
                imageVector = if (action == null) CompoundIcons.Extensions() else CompoundIcons.Error(),
                contentDescription = null,
                tint = ElementTheme.colors.iconSecondary,
                modifier = Modifier.size(32.dp),
            )
            Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium, color = ElementTheme.colors.textPrimary, textAlign = TextAlign.Center)
            if (hint != null) {
                Text(text = hint, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary, textAlign = TextAlign.Center)
            }
            if (action != null) Box(Modifier.padding(top = 8.dp)) { action() }
        }
        DescribeNewButton(describeNew, Modifier.padding(horizontal = SCREEN_MARGIN).padding(bottom = 12.dp))
    }
}

/** The person's agents, to start the new one with (I6 § 2.1 step 5, as the room's «Interactive post» asks). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentChoice(agents: ImmutableList<AgentCard>, onPick: (AgentCard) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column {
            Text(
                text = stringResource(SpiralStrings.screen_agent_picker_title),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            agents.forEach { agent ->
                ListItem(onClick = { onPick(agent) }, content = { Text(agent.displayName) })
            }
        }
    }
}

private val SCREEN_MARGIN = 16.dp
private val ROW_HEIGHT = 56.dp
private val LINE = RoundedCornerShape(SpiralRadius.thumbnail / 2) // a placeholder line
private const val PLACEHOLDER_ROWS = 4
private val PLACEHOLDERS_AFTER = 250.milliseconds

@PreviewsDayNight
@Composable
internal fun SpiralYoursViewPreview(@PreviewParameter(SpiralYoursStatePreviewParam::class) state: SpiralYoursState) = ElementPreview {
    SpiralYoursView(
        state = state,
        roomName = "Family",
        agents = null,
        onPickAgent = {},
        onDismissAgents = {},
        onBack = {},
        now = PREVIEW_NOW,
    )
}
