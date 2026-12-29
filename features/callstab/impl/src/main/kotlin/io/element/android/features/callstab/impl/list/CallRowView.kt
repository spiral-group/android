/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.matrix.ui.components.forMatrixIdIfOne
import io.element.android.libraries.matrix.ui.spiral.lineIcon
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch

private val minHeight = 72.dp

/** With the text: at 200 % too it is what says that a tap starts a video call. */
private val callIconSize = 16.sp
private val pageMargin = 16.dp
private const val LARGE_FONT_SCALE = 1.5f
private const val LARGEST_FONT_SCALE = 2f

/** The time goes under the call, as in Chats, and the name takes the lines it needs. */
internal val hasLargeFont: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDensity.current.fontScale >= LARGE_FONT_SCALE

/** The avatar gives its place to the words, as in Chats. */
private val hasLargestFont: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDensity.current.fontScale >= LARGEST_FONT_SCALE

/**
 * A row of the list, swiped to the start to be deleted. To a screen reader it is one element, with everything it does as its actions.
 *
 * @param row what it shows.
 * @param isSelecting rows are being selected: a tap selects, and nothing is swiped.
 * @param isSelected it is one of the selected.
 * @param onClick a tap: the call back, the call that goes on, the group's chat, or the selection.
 * @param onLongClick the selection begins with it.
 * @param onCallBack a screen reader's call back, chosen by its name.
 * @param onOpenChat (i), or a screen reader's «Open chat».
 * @param onDelete swiped away, or a screen reader's «Delete»: it is asked about, and stays until it is gone.
 * @param modifier the modifier of the row.
 */
@Composable
internal fun CallRowView(
    row: CallRowState,
    isSelecting: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCallBack: (SpiralCall.Kind) -> Unit,
    onOpenChat: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swipeState = rememberSwipeToDismissBoxState()
    val coroutineScope = rememberCoroutineScope()
    SwipeToDismissBox(
        state = swipeState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        gesturesEnabled = row.canDelete && !isSelecting,
        onDismiss = {
            if (it == SwipeToDismissBoxValue.EndToStart) onDelete()
            coroutineScope.launch { swipeState.reset() }
        },
        backgroundContent = { SwipeBackground() },
    ) {
        val description = row.description()
        val callBack = row.tap as? SpiralCallTap.CallBack
        val callLabel = callBack?.let { stringResource(it.kind.label) }
        val openLabel = stringResource(SpiralStrings.screen_agent_in_room_open_chat)
        val deleteLabel = stringResource(CommonStrings.action_delete)
        val actions = buildList {
            if (callBack != null && callLabel != null) add(action(callLabel) { onCallBack(callBack.kind) })
            add(action(openLabel, onOpenChat))
            if (row.canDelete) add(action(deleteLabel, onDelete))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isSelected) ElementTheme.colors.bgSubtleSecondary else ElementTheme.colors.bgCanvasDefault)
                .combinedClickable(
                    // While selecting, a call that goes on is nothing to tap
                    enabled = !isSelecting || row.canDelete,
                    // A call that goes on opens, or its chat does: named for neither
                    onClickLabel = (callLabel ?: openLabel).takeUnless { isSelecting || row.isRunning },
                    onClick = onClick,
                    onLongClick = onLongClick.takeIf { row.canDelete },
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                    if (isSelecting) selected = isSelected else customActions = actions
                }
                .testTag(TestTags.spiralCallsRow),
        ) {
            CallRowContent(
                row = row,
                modifier = Modifier.clearAndSetSemantics {},
            ) {
                CallRowEnd(isSelecting = isSelecting, isSelected = isSelected, canSelect = row.canDelete, onOpenChat = onOpenChat)
            }
        }
    }
}

/** What a row shows; [end] is its button's place. */
@Composable
internal fun CallRowContent(row: CallRowState, modifier: Modifier = Modifier, end: @Composable () -> Unit) {
    CallRowLayout(
        modifier = modifier,
        avatar = {
            Avatar(
                avatarData = row.avatar,
                avatarType = row.avatarType,
                showsAgentBadge = false,
            )
        },
        time = { CallRowTime(row.time) },
        end = end,
        margin = { if (row.call.hasOutgoingArrow) OutgoingArrow() },
    ) {
        CallRowNameLine(row)
        CallRowLine(row)
        if (hasLargeFont) CallRowTime(row.time)
    }
}

private val SpiralCall.Kind.label: Int
    get() = when (this) {
        SpiralCall.Kind.Voice -> CommonStrings.action_voice_call
        SpiralCall.Kind.Video -> CommonStrings.action_video_call
    }

private fun action(label: String, onAction: () -> Unit) = CustomAccessibilityAction(label) {
    onAction()
    true
}

/**
 * One's own ring, where the words under the name say whose it was too: the arrow is never the only sign of it. Not a group's call, nor one
 * the facts say no more about than that it ended.
 */
private val SpiralCall.hasOutgoingArrow: Boolean
    get() = direction == SpiralCall.Direction.Outgoing && when (val outcome = outcome) {
        is SpiralCall.Outcome.Answered,
        SpiralCall.Outcome.Cancelled -> true
        is SpiralCall.Outcome.Declined -> !outcome.isByMe
        is SpiralCall.Outcome.Running -> !outcome.isGroup && outcome.isCallerAlone
        is SpiralCall.Outcome.Group,
        is SpiralCall.Outcome.GroupDeclined,
        SpiralCall.Outcome.Ended,
        SpiralCall.Outcome.Missed,
        SpiralCall.Outcome.Ringing -> false
    }

/** In the margin, so that the faces and the names stand in one line whoever rang. */
@Composable
private fun OutgoingArrow() {
    Box(modifier = Modifier.size(pageMargin), contentAlignment = Alignment.Center) {
        Icon(
            modifier = Modifier
                .size(12.dp)
                .testTag(TestTags.spiralCallsRowOutgoing),
            imageVector = CompoundIcons.ArrowUpRight(),
            // The words say it
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
        )
    }
}

/**
 * The geometry of a row, and of its placeholder (operator, 2026-12-23, `DESIGNS/calls-row-1.0.5.md`, and 2026-12-24,
 * `DESIGNS/calls-redesign-2026-12-24`): the picture as large as in Chats and as far from the words, the time and the button, each in the
 * middle of the row's height. The time stands beside the button at its own width; with a large font it is left out here, and [content] has
 * it under the words. [margin] is what stands before the picture, in the page's margin.
 */
@Composable
internal fun CallRowLayout(
    avatar: @Composable () -> Unit,
    time: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    margin: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(pageMargin)) { margin() }
        if (!hasLargestFont) {
            avatar()
            Spacer(modifier = Modifier.width(16.dp))
        }
        Column(modifier = Modifier.weight(1f), content = content)
        if (!hasLargeFont) Box(modifier = Modifier.padding(start = 8.dp)) { time() }
        // The icon stands 14 dp from the edge; a finger's 48 dp lie around it, over the end of the time
        Box(modifier = Modifier.size(width = 44.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.offset(x = (-4).dp).requiredSize(48.dp), contentAlignment = Alignment.Center) { end() }
        }
    }
}

@Composable
private fun CallRowNameLine(row: CallRowState) {
    val name = row.shownName()
    Row {
        val color = if (row.call.isMissed) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary
        Text(
            modifier = Modifier
                .weight(1f, fill = false)
                .alignByBaseline(),
            // Beside a name of several lines the count would take a column of its own
            text = if (hasLargeFont) row.nameAndCount(name) else name,
            style = ElementTheme.typography.fontBodyLgMedium.forMatrixIdIfOne(name),
            color = color,
            maxLines = if (hasLargeFont) 4 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        // The name gives way first
        if (row.callIds.size > 1 && !hasLargeFont) {
            Text(
                modifier = Modifier
                    .padding(start = 4.dp)
                    .alignByBaseline(),
                text = countText(row.callIds.size),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = color,
                maxLines = 1,
            )
        }
    }
}

private fun countText(count: Int) = "($count)"

private fun CallRowState.nameAndCount(shownName: String) = if (callIds.size > 1) "$shownName ${countText(callIds.size)}" else shownName

/** As in Chats. */
@Composable
private fun CallRowState.shownName(): String = name ?: stringResource(CommonStrings.common_no_room_name)

@Composable
private fun CallRowTime(time: String) {
    Text(
        text = time,
        style = ElementTheme.typography.fontBodySmMedium,
        color = ElementTheme.colors.textSecondary,
        maxLines = 1,
    )
}

/**
 * What the call came to, in the words of the chat's row in Chats; a missed call is red in the name alone. An icon stands before them in two
 * cases only: a call that goes on, and one with video, as a tap calls back the same way.
 */
@Composable
private fun CallRowLine(row: CallRowState) {
    val isGoingOn = SpiralCallWords.icon(row.call) == SpiralCallWords.Icon.Running
    val color = if (isGoingOn) ElementTheme.colors.textSuccessPrimary else ElementTheme.colors.textSecondary
    val icon = when {
        isGoingOn -> row.call.lineIcon()
        row.call.kind == SpiralCall.Kind.Video -> CompoundIcons.VideoCall()
        else -> null
    }
    Row {
        if (icon != null) {
            // In the middle of the first line, whatever the font
            Box(
                modifier = Modifier
                    .padding(end = 6.dp)
                    .height(ElementTheme.typography.fontBodyMdRegular.lineHeight.toDp()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    modifier = Modifier.size(callIconSize.toDp()),
                    imageVector = icon,
                    // The words say it, and to a screen reader the row does
                    contentDescription = null,
                    tint = color,
                )
            }
        }
        Text(
            text = row.line(),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = color,
            // The length is at its end: a narrow screen takes a second line for it
            maxLines = if (hasLargeFont) 3 else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** (i), or whether the row is selected, in the same place, so that selecting moves nothing. */
@Composable
private fun CallRowEnd(isSelecting: Boolean, isSelected: Boolean, canSelect: Boolean, onOpenChat: () -> Unit) {
    when {
        !isSelecting -> IconButton(onClick = onOpenChat) {
            // The row has it among its actions
            Icon(imageVector = CompoundIcons.Info(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
        }
        isSelected -> Icon(imageVector = CompoundIcons.CheckCircleSolid(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
        // A call that still goes on can't be deleted
        canSelect -> Icon(imageVector = CompoundIcons.Circle(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
    }
}

@Composable
private fun SwipeBackground() {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(ElementTheme.colors.bgCriticalPrimary)
            .padding(horizontal = 16.dp)
            .clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = CompoundIcons.Delete(), contentDescription = null, tint = ElementTheme.colors.iconOnSolidPrimary)
        Text(
            text = stringResource(CommonStrings.action_delete),
            style = ElementTheme.typography.fontBodyMdMedium,
            color = ElementTheme.colors.textOnSolidPrimary,
        )
    }
}

@Composable
private fun CallRowState.line(): String {
    val shownName = shownName()
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(call, shownName, resources, locale) {
        SpiralCallWords.historyLine(call, callerName = shownName, locale, SpiralPlainText.Words { id, args -> resources.getString(id, *args) })
    }
}

/** Who, how many, what came of it, voice or video, how long, when. */
@Composable
private fun CallRowState.description(): String {
    val shownName = shownName()
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(this, shownName, resources, locale) {
        val words = SpiralPlainText.Words { id, args -> resources.getString(id, *args) }
        listOfNotNull(
            nameAndCount(shownName),
            SpiralCallWords.historyTitle(call, callerName = shownName, words),
            words.get(call.kind.label),
            SpiralCallWords.length(call)?.let { SpiralCallWords.spokenListLengthText(it, locale) },
            spokenTime,
        ).joinToString()
    }
}
