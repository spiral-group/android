/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.rules.ActivityActionText
import io.element.android.libraries.agents.api.rules.ActivityReasonText
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Instant

/** One action in a list of activity, with what it is shown with. */
@Immutable
data class ActivityItem(
    val row: ActivityRow,
    /** The hub's rows start with it; an agent's own list has none. */
    val agentName: String?,
    val room: RoomLabel?,
    /** What a tap opens; `null` is not tappable, as every row of the hub. */
    val opens: ActivityTarget? = null,
)

/** Where a row of an agent's activity goes (W5 § 8): its card, else its chat when this device is in it. */
@Immutable
sealed interface ActivityTarget {
    data class Approval(val id: ApprovalId) : ActivityTarget

    data class Room(val roomId: RoomId) : ActivityTarget
}

/** An activity list, the hub's or an agent's (W5 § 8). */
@Immutable
sealed interface ActivityListState {
    data object Loading : ActivityListState

    /** The first page failed. */
    data object Failed : ActivityListState

    /** Read, empty, and no page follows. */
    data object Empty : ActivityListState

    data class Rows(val items: ImmutableList<ActivityItem>, val more: LoadMore) : ActivityListState
}

/** [more] is what the presenter knows of a next page on its way. */
internal fun AgentsRead<Paged<ActivityRow>>.toActivityListState(
    more: LoadMore?,
    spaces: AgentSpaces?,
    rooms: Map<String, RoomOnDevice>,
    withAgentNames: Boolean,
    targetOf: (ActivityRow) -> ActivityTarget? = { null },
): ActivityListState = when (this) {
    AgentsRead.Loading -> ActivityListState.Loading
    is AgentsRead.Failed -> ActivityListState.Failed
    is AgentsRead.Loaded -> when {
        value.items.isEmpty() && value.nextCursor == null -> ActivityListState.Empty
        else -> ActivityListState.Rows(
            items = value.items.map { row ->
                ActivityItem(
                    row = row,
                    agentName = if (withAgentNames) spaces?.card(row.agentId)?.displayName else null,
                    room = roomLabel(row.roomId, rooms),
                    opens = targetOf(row),
                )
            }.toImmutableList(),
            more = when {
                value.nextCursor == null -> LoadMore.None
                else -> more ?: LoadMore.Ready
            },
        )
    }
}

/** The rows, then what follows the last one: the next page is asked for when it comes into view. */
internal fun LazyListScope.activityRows(
    rows: ActivityListState.Rows,
    now: Instant,
    onLoadMore: () -> Unit,
    onSelect: (ActivityItem) -> Unit = {},
) {
    items(rows.items, key = { "activity_${it.row.id}" }) { item ->
        ActivityItemRow(item = item, now = now, onClick = item.opens?.let { { onSelect(item) } })
    }
    when (rows.more) {
        LoadMore.None -> Unit
        LoadMore.Ready -> item(key = "activity_more") {
            LaunchedEffect(Unit) { onLoadMore() }
            LoadMoreRow()
        }
        LoadMore.Loading -> item(key = "activity_more") { LoadMoreRow() }
        LoadMore.Failed -> item(key = "activity_more") {
            ListItem(
                trailingContent = ListItemContent.Custom {
                    TextButton(text = stringResource(CommonStrings.action_retry), onClick = onLoadMore)
                },
            ) {
                Text(text = stringResource(SpiralStrings.screen_agent_activity_load_more_failed), color = ElementTheme.colors.textCriticalPrimary)
            }
        }
    }
}

/** Tappable only where it [ActivityItem.opens] something (W5 § 8). */
@Composable
internal fun ActivityItemRow(
    item: ActivityItem,
    now: Instant,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val row = item.row
    val reason = ActivityReasonText.of(row.policyReason, row.capability)?.let { stringResource(it.res()) }
    val room = item.room?.let { roomLabelText(it) }
    val details = listOfNotNull(item.agentName, reason, relativeTime(row.createdAt, now), room)
        .joinToString(stringResource(SpiralStrings.common_call_length_separator))
    ListItem(
        modifier = modifier,
        onClick = onClick,
        leadingContent = ListItemContent.Icon(IconSource.Vector(row.icon())),
        supportingContent = { Text(details) },
        // Wraps rather than cut in a large font, unlike ListItemContent.Text (A5)
        trailingContent = ListItemContent.Custom {
            Text(modifier = Modifier.widthIn(max = OUTCOME_MAX_WIDTH), text = stringResource(row.outcome.res()), textAlign = TextAlign.End)
        },
    ) {
        Text(stringResource(ActivityActionText.of(row.capability).res()))
    }
}

@Composable
internal fun roomLabelText(label: RoomLabel): String = when (label) {
    is RoomLabel.Named -> label.name
    RoomLabel.AConversation -> stringResource(SpiralStrings.common_a_conversation)
}

@Composable
private fun ActivityRow.icon() = when (capability) {
    "messenger.reply_in_room", "messenger.reply_in_owner_dm" -> CompoundIcons.Chat()
    "messenger.dm_owner" -> CompoundIcons.Notifications()
    else -> CompoundIcons.History()
}

/** As high as a row, so the list doesn't move when the page comes. */
@Composable
private fun LoadMoreRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(SpiralStrings.screen_agent_activity_load_more), color = ElementTheme.colors.textSecondary)
    }
}

/** [count] rows of an icon and two lines, after the delay. */
@Composable
internal fun ActivityPlaceholderRows(modifier: Modifier = Modifier, count: Int = 3) {
    AfterPlaceholderDelay(modifier = modifier) {
        Column {
            repeat(count) { PlaceholderListRow(modifier = Modifier.silentPlaceholder()) }
        }
    }
}

/** As wide as ListItemContent.Text lets a trailing text be. */
private val OUTCOME_MAX_WIDTH = 128.dp
