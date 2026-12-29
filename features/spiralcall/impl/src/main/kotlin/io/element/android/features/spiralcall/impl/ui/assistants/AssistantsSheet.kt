/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.language.languageTitle
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.features.spiralcall.impl.ui.textWidth
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/**
 * The assistants' sheet (W8 § 10): half the screen at first, so that the call stays in view, and all of it when it is drawn up. Its
 * height is the person's: no page, question or card changes it. Where half the screen doesn't hold the four buttons and «Start
 * translation» (a small phone, a large text size, a phone on its side), it has the one height that does, as far as the screen goes, and
 * the answers stand at its foot: whatever has to scroll over them, the button is there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantsSheet(state: AssistantsPageState, eventSink: (AssistantsEvent) -> Unit) {
    // Read out here: inside, the window is the sheet's
    val hasHalf = isHalfEnough()
    val resting = restingHeight()
    ModalBottomSheet(
        onDismissRequest = { eventSink(AssistantsEvent.Close) },
        scrollable = false,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = if (hasHalf) {
                setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
            } else {
                setOf(SheetValue.Hidden, SheetValue.Expanded)
            },
        ),
    ) {
        // A question is taken back, a page left, and only then does the sheet close
        BackHandler(enabled = state.page != AssistantsPage.Own || state.question?.isForBack == true) { eventSink(AssistantsEvent.Back) }
        AssistantsSheetContent(state, eventSink, if (hasHalf) Modifier.fillMaxSize() else Modifier.height(resting), areAnswersAtFoot = !hasHalf)
        QuestionTold(state)
    }
}

/** What the sheet rests at holds: its handle and head, the four buttons in the rows they need, the translation's question and its button. */
@Composable
private fun neededHeight(): Dp {
    val isStacked = textWidth() < STACKED_BELOW_DP
    val rows = if (isStacked) 2 else 1
    val still = 200.dp + 80.dp * rows
    // The title, two lines of status, the buttons' names, then the question's title, three lines under it and its language
    val words = 22 + 32 + 16 * rows + 22 + 48 + if (isStacked) 22 else 0
    return still + words.dp * LocalDensity.current.fontScale
}

@Composable
internal fun restingHeight(): Dp = neededHeight().coerceAtMost(windowHeight() * MOST_OF_SCREEN)

@Composable
internal fun isHalfEnough(): Boolean = windowHeight() / 2 >= neededHeight()

@Composable
internal fun windowHeight(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

/** A page: its head stays, what is under it scrolls; with [areAnswersAtFoot] its buttons stay too. */
@Composable
internal fun AssistantsSheetContent(
    state: AssistantsPageState,
    eventSink: (AssistantsEvent) -> Unit,
    modifier: Modifier = Modifier,
    areAnswersAtFoot: Boolean = false,
) {
    Column(modifier = modifier) {
        AnimatedContent(
            targetState = state,
            contentKey = { it.page },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "page",
            modifier = Modifier.weight(1f),
        ) { page ->
            Column(Modifier.fillMaxSize()) {
                Head(page, eventSink)
                // A preview runs no effects, so it stands scrolled as far as it goes; the app stops at the question's first line
                val scroll = rememberScrollState(if (page.question != null && LocalInspectionMode.current) Int.MAX_VALUE else 0)
                var blocksTop by remember { mutableIntStateOf(0) }
                LaunchedEffect(page.question) { if (page.question == null) scroll.animateScrollTo(0) else scroll.keepInView { blocksTop } }
                val (answers, rest) = page.blocks.partition { areAnswersAtFoot && it is AssistantsBlock.Action }
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp).padding(bottom = if (answers.isEmpty()) 24.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LoadingSlot(page.isLoading) {
                        page.dock?.let { AssistantsDock(it, onTap = { job -> eventSink(AssistantsEvent.TapJob(job)) }) }
                    }
                    Blocks(rest.toImmutableList(), eventSink, Modifier.onPlaced { blocksTop = it.positionInParent().y.roundToInt() })
                }
                if (answers.isNotEmpty()) Blocks(answers.toImmutableList(), eventSink, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp))
            }
        }
    }
    val removal = state.removal
    if (removal?.question != null && removal.isAsked) {
        ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_native_call_assistants_remove_from_call),
            content = removal.question.words(),
            submitText = stringResource(SpiralStrings.screen_native_call_assistants_remove),
            destructiveSubmit = true,
            onSubmitClick = { eventSink(AssistantsEvent.Remove) },
            onDismiss = { eventSink(AssistantsEvent.DismissRemove) },
        )
    }
}

@Composable
private fun Blocks(blocks: ImmutableList<AssistantsBlock>, eventSink: (AssistantsEvent) -> Unit, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = blocks,
        // A change of what stands there fades; a spinner or a word in it doesn't
        contentKey = { shown -> shown.map { (it as? AssistantsBlock.Notice)?.title ?: it::class } },
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "blocks",
        modifier = modifier,
    ) { shown ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (block in shown) Block(block, eventSink)
        }
    }
}

/**
 * A question that comes under the button tapped is scrolled to, as far as its first line: it can be longer than what is left of the sheet.
 * The room to scroll grows with it as it comes in.
 */
private suspend fun ScrollState.keepInView(top: () -> Int) = snapshotFlow { minOf(maxValue, top()) }.collectLatest { animateScrollTo(it) }

/** What was asked or explained, for a screen reader: the finger stays on the button it came from (iOS question 404). */
@Composable
private fun QuestionTold(state: AssistantsPageState) {
    val notice = state.blocks.firstNotNullOfOrNull { it as? AssistantsBlock.Notice }.takeIf { state.question != null }
    val words = listOfNotNull(notice?.title?.words(), notice?.detail?.words()).joinToString(". ")
    val view = LocalView.current
    LaunchedEffect(state.question) {
        @Suppress("DEPRECATION")
        if (words.isNotEmpty()) view.announceForAccessibility(words)
    }
}

@Composable
private fun Head(page: AssistantsPageState, eventSink: (AssistantsEvent) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (page.page != AssistantsPage.Own) {
            IconButton(onClick = { eventSink(AssistantsEvent.Back) }) {
                Icon(CompoundIcons.ArrowLeft(), contentDescription = stringResource(CommonStrings.action_back))
            }
        }
        val face = page.face
        when {
            face != null -> AgentAvatar(face, AvatarSize.UserListItem, Modifier.padding(end = 12.dp))
            page.isLoading -> Box(Modifier.padding(end = 12.dp).size(32.dp).background(ElementTheme.colors.placeholderBackground, CircleShape))
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
            Text(
                text = page.title.words(),
                style = ElementTheme.typography.fontBodyLgMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // Two lines' height always: a status that comes or gets longer moves nothing. A screen reader has all of one that is cut
            Text(
                text = page.status?.words() ?: " ",
                style = ElementTheme.typography.fontBodySmRegular,
                color = if (page.isStatusCritical) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            page.ownAgentId != null || page.removal != null -> OwnMenu(page.ownAgentId, page.removal, eventSink)
            // Its place, for the title to stand still as it comes
            page.isLoading -> Spacer(Modifier.size(48.dp))
        }
        IconButton(onClick = { eventSink(AssistantsEvent.Close) }) {
            Icon(CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
        }
    }
}

/** The rare ones, as on iOS: my assistant's profile and my limit, then taking it out of the call. */
@Composable
private fun OwnMenu(agentId: String?, removal: AssistantRemoval?, eventSink: (AssistantsEvent) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        if (removal?.isBusy == true) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
        } else {
            IconButton(onClick = { isOpen = true }) {
                Icon(CompoundIcons.OverflowVertical(), contentDescription = stringResource(SpiralStrings.a11y_native_call_assistants_more))
            }
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            AssistantMenuItems(agentId, isRemovable = removal != null) { event ->
                isOpen = false
                eventSink(event)
            }
        }
    }
}

@Composable
internal fun ColumnScope.AssistantMenuItems(agentId: String?, isRemovable: Boolean, onPick: (AssistantsEvent) -> Unit) {
    if (agentId != null) {
        DropdownMenuItem(
            text = { Text(stringResource(SpiralStrings.screen_native_call_assistants_menu_profile)) },
            leadingIcon = { Icon(CompoundIcons.UserProfile(), contentDescription = null) },
            onClick = { onPick(AssistantsEvent.Do(AssistantsAction.OpenProfile(agentId))) },
        )
        DropdownMenuItem(
            text = { Text(stringResource(SpiralStrings.screen_native_call_assistants_my_limit)) },
            leadingIcon = { Icon(AssistantsIcon.Limit.vector(), contentDescription = null) },
            onClick = { onPick(AssistantsEvent.Do(AssistantsAction.OpenLimit(agentId))) },
        )
    }
    if (isRemovable) {
        DropdownMenuItem(
            text = {
                Text(stringResource(SpiralStrings.screen_native_call_assistants_remove_from_call), color = ElementTheme.colors.textCriticalPrimary)
            },
            leadingIcon = { Icon(CompoundIcons.Leave(), contentDescription = null, tint = ElementTheme.colors.iconCriticalPrimary) },
            onClick = { onPick(AssistantsEvent.AskRemove) },
        )
    }
}

@Composable
private fun Block(block: AssistantsBlock, eventSink: (AssistantsEvent) -> Unit) {
    when (block) {
        AssistantsBlock.Placeholder -> PlaceholderRow()
        is AssistantsBlock.Notice -> Notice(block)
        is AssistantsBlock.Language -> LanguageRow(
            icon = CompoundIcons.Translate(),
            title = block.title.words(),
            language = block.language,
            onClick = { eventSink(AssistantsEvent.PickLanguage) },
            detail = block.detail?.words(),
        )
        is AssistantsBlock.PocketSide -> LanguageRow(
            icon = if (block.isMine) CompoundIcons.MicOn() else CompoundIcons.User(),
            title = stringResource(
                if (block.isMine) SpiralStrings.screen_native_call_assistants_i_speak else SpiralStrings.screen_native_call_assistants_neighbour
            ),
            language = block.language,
            onClick = { eventSink(if (block.isMine) AssistantsEvent.PickLanguage else AssistantsEvent.PickNeighbour) },
        )
        is AssistantsBlock.Fact -> FactRow(block)
        is AssistantsBlock.Action -> ActionButton(block, onClick = { eventSink(AssistantsEvent.Do(block.action)) })
        is AssistantsBlock.Caption -> Text(
            text = block.text.words(),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        is AssistantsBlock.Others -> OthersRow(block, onClick = { eventSink(AssistantsEvent.OpenOthers) })
        is AssistantsBlock.Assistant -> AssistantRow(block, onClick = { eventSink(block.event) })
    }
}

/** Read out when it comes: it stands where the tap that brought it was, and takes no focus. */
@Composable
private fun Notice(notice: AssistantsBlock.Notice) {
    val isCritical = notice.tone == AssistantsBlock.Notice.Tone.Critical
    IconRow(
        icon = notice.icon,
        isIconCritical = notice.tone != AssistantsBlock.Notice.Tone.Plain,
        modifier = Modifier
            .clip(ROW_SHAPE)
            .background(if (isCritical) ElementTheme.colors.bgCriticalSubtle else ElementTheme.colors.bgSubtleSecondary)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            text = notice.title.words(),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = if (isCritical) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
        )
        notice.detail?.let { Text(it.words(), style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary) }
    }
}

@Composable
private fun FactRow(fact: AssistantsBlock.Fact) {
    IconRow(fact.icon, isIconCritical = fact.isCritical, modifier = Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {}) {
        Text(fact.title.words(), style = ElementTheme.typography.fontBodyLgMedium)
        fact.detail?.let { Text(it.words(), style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary) }
    }
}

@Composable
private fun IconRow(icon: AssistantsIcon, isIconCritical: Boolean, modifier: Modifier = Modifier, texts: @Composable () -> Unit) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            imageVector = icon.vector(),
            contentDescription = null,
            tint = if (isIconCritical) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconPrimary,
            modifier = Modifier.size(24.dp),
        )
        Column(Modifier.weight(1f)) { texts() }
    }
}

/**
 * «Translate into · Ukrainian ›». The language goes under the words at a large text size, and where both don't fit in a line («Chinese
 * (Traditional)»), so neither is broken. Without a [detail] the row is as high as two lines always: another language doesn't move what is
 * under it.
 */
@Composable
private fun LanguageRow(icon: ImageVector, title: String, language: LanguageLabel?, onClick: () -> Unit, detail: String? = null) {
    val locale = LocalConfiguration.current.locales[0]
    val twoLines = with(LocalDensity.current) { ElementTheme.typography.fontBodyLgMedium.lineHeight.toDp() } * 2 + 16.dp
    TapRow(onClick, if (detail == null) Modifier.heightIn(min = twoLines) else Modifier) {
        Icon(icon, contentDescription = null, tint = ElementTheme.colors.iconPrimary)
        TitleAndValue(
            isStacked = textWidth() < STACKED_BELOW_DP,
            title = { Text(title, style = ElementTheme.typography.fontBodyLgMedium) },
            detail = { detail?.let { Text(it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary) } },
            value = {
                if (language != null) {
                    Text(
                        text = languageTitle(language.code, locale, language.catalogName),
                        style = ElementTheme.typography.fontBodyLgRegular,
                        color = ElementTheme.colors.textActionAccent,
                    )
                }
            },
            modifier = Modifier.weight(1f),
        )
        Icon(CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
    }
}

/** [title] over [detail], and [value] beside them at the end; under them when [isStacked], or when it doesn't fit beside the title. */
@Composable
private fun TitleAndValue(
    isStacked: Boolean,
    title: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    value: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(contents = listOf(title, detail, value), modifier = modifier) { (titles, details, values), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = values.firstOrNull()
        val besideWidth = end?.let { it.maxIntrinsicWidth(loose.maxHeight) + 12.dp.roundToPx() } ?: 0
        val isUnder = end != null && (isStacked || titles.first().maxIntrinsicWidth(loose.maxHeight) + besideWidth > loose.maxWidth)
        val words = (titles + details).map { it.measure(if (isUnder) loose else loose.copy(maxWidth = loose.maxWidth - besideWidth)) }
        val last = end?.measure(loose)
        val wordsHeight = words.sumOf { it.height }
        val lastHeight = last?.height ?: 0
        val height = if (isUnder) wordsHeight + lastHeight else maxOf(wordsHeight, lastHeight)
        layout(constraints.maxWidth, height) {
            var y = if (isUnder) 0 else (height - wordsHeight) / 2
            for (one in words) {
                one.placeRelative(0, y)
                y += one.height
            }
            if (isUnder) last?.placeRelative(0, y) else last?.placeRelative(constraints.maxWidth - last.width, (height - lastHeight) / 2)
        }
    }
}

@Composable
private fun OthersRow(row: AssistantsBlock.Others, onClick: () -> Unit) {
    TapRow(onClick) {
        Icon(CompoundIcons.Group(), contentDescription = null, tint = ElementTheme.colors.iconPrimary)
        Text(
            text = stringResource(SpiralStrings.screen_native_call_assistants_in_call_more, row.count),
            style = ElementTheme.typography.fontBodyLgMedium,
            modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            for (face in row.faces) AgentAvatar(face, AvatarSize.SpaceMember)
        }
        Icon(CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
    }
}

@Composable
private fun AssistantRow(row: AssistantsBlock.Assistant, onClick: () -> Unit) {
    val isPicked = row.isPicked
    TapRow(
        onClick = onClick,
        isEnabled = !row.isBusy,
        modifier = if (isPicked == null) {
            Modifier
        } else {
            Modifier.semantics {
                role = Role.RadioButton
                selected = isPicked
            }
        },
    ) {
        AgentAvatar(row.agent, AvatarSize.UserListItem)
        Column(Modifier.weight(1f)) {
            Text(row.title.words(), style = ElementTheme.typography.fontBodyLgMedium)
            row.detail?.let { Text(it.words(), style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary) }
        }
        // The same place whichever it is
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            when {
                row.isBusy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                isPicked == null -> Icon(CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
                isPicked -> Icon(CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
            }
        }
    }
}

@Composable
private fun TapRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .clickable(enabled = isEnabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun ActionButton(action: AssistantsBlock.Action, onClick: () -> Unit) {
    val label = action.label.words()
    // Busy, it says so and takes no second tap
    val onTap = { if (!action.isBusy) onClick() }
    when (action.style) {
        AssistantsBlock.Action.Style.Primary,
        AssistantsBlock.Action.Style.DestructivePrimary -> Button(
            text = label,
            onClick = onTap,
            enabled = action.isEnabled,
            showProgress = action.isBusy,
            destructive = action.style == AssistantsBlock.Action.Style.DestructivePrimary,
            modifier = Modifier.fillMaxWidth(),
        )
        AssistantsBlock.Action.Style.Secondary,
        AssistantsBlock.Action.Style.Destructive -> TextButton(
            text = label,
            onClick = onTap,
            enabled = action.isEnabled,
            showProgress = action.isBusy,
            destructive = action.style == AssistantsBlock.Action.Style.Destructive,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PlaceholderRow() {
    val loading = stringResource(CommonStrings.common_loading)
    LoadingSlot(isLoading = true) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clearAndSetSemantics { contentDescription = loading },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(24.dp).background(ElementTheme.colors.placeholderBackground, CircleShape))
            Box(Modifier.width(160.dp).size(width = 160.dp, height = 16.dp).background(ElementTheme.colors.placeholderBackground, CircleShape))
        }
    }
}

/** In its place from the first frame; seen, while it loads, only when that takes a moment. */
@Composable
private fun LoadingSlot(isLoading: Boolean, content: @Composable () -> Unit) {
    val isPreview = LocalInspectionMode.current
    var isShown by remember(isLoading) { mutableStateOf(!isLoading || isPreview) }
    LaunchedEffect(isLoading) {
        delay(PLACEHOLDER_DELAY_MS)
        isShown = true
    }
    Box(Modifier.alpha(if (isShown) 1f else 0f)) { content() }
}

private val ROW_SHAPE = RoundedCornerShape(12.dp) // raw: as the capsule's and the pill's, the call's own shapes

private const val PLACEHOLDER_DELAY_MS = 250L

private const val MOST_OF_SCREEN = 0.85f

/** The [textWidth] under which a row's value goes under its words. */
internal const val STACKED_BELOW_DP = 300f
