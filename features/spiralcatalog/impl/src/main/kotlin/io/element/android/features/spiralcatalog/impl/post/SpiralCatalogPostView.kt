/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.spiralcatalog.impl.ui.CatalogCardMetrics
import io.element.android.features.spiralcatalog.impl.ui.CatalogStill
import io.element.android.features.spiralcatalog.impl.ui.rememberCatalogStill
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralIcons
import io.element.android.libraries.designsystem.spiral.SpiralTryBanner
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogFact
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlin.math.abs

/**
 * A template's page (I7 § 1.4, § 1.6): the pill, the try banner, the post in front played through [LocalSpiralPostTimeline] and the others'
 * stills, the description and facts, and the action row. Every action goes to [state]'s sink; [onBack] leaves the page.
 */
@Composable
fun SpiralCatalogPostView(state: SpiralCatalogPostState, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        containerColor = ElementTheme.colors.bgCanvasDefault,
        topBar = {
            TopAppBar(
                title = { state.pill?.let { Pill(it) } },
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        if (state.pages.isEmpty()) {
            // The catalogue is read for a link's page: the page's own place, no layout to jump from
            Box(Modifier.fillMaxSize().padding(padding))
        } else {
            Pager(state, Modifier.fillMaxSize().padding(padding))
        }
    }
    if (state.isSending) {
        // Nothing else is done on the page meanwhile, Back included (as a draft's send)
        BackHandler {}
        ProgressDialog(text = stringResource(SpiralStrings.screen_room_interactive_draft_publishing))
    }
    state.agentPicker?.let { agents ->
        CatalogAgentPicker(agents, onPick = { state.eventSink(SpiralCatalogPostEvent.PickAgent(it.userId)) }, onDismiss = {
            state.eventSink(SpiralCatalogPostEvent.DismissPicker)
        })
    }
}

/** «[section] · n of N», one element for a screen reader and the screen's heading. */
@Composable
private fun Pill(pill: CatalogPill) {
    val position = stringResource(SpiralStrings.screen_interactive_catalog_page_position, pill.number, pill.count)
    Text(
        text = if (pill.section.isEmpty()) position else pill.section + stringResource(SpiralStrings.common_call_length_separator) + position,
        style = ElementTheme.typography.fontBodyMdMedium,
        color = ElementTheme.colors.textPrimary,
        maxLines = 2,
        modifier = Modifier.semantics { heading() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pager(state: SpiralCatalogPostState, modifier: Modifier = Modifier) {
    val pagerState = rememberPagerState(initialPage = state.page) { state.pages.size }
    val sink by rememberUpdatedState(state.eventSink)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { sink(SpiralCatalogPostEvent.ShowPage(it)) }
    }
    HorizontalPager(
        state = pagerState,
        key = { state.pages[it].item.id },
        // The page beside the one in front is drawn, so a swipe finds its still there
        beyondViewportPageCount = 1,
        // A thread with the agent starting from this page: the page stays until it opens
        userScrollEnabled = !state.isStarting,
        modifier = modifier,
    ) { index ->
        PostPage(
            page = state.pages[index],
            roomName = state.roomName,
            isCurrent = index == state.page,
            isStarting = state.isStarting,
            eventSink = state.eventSink,
        )
    }
}

@Composable
private fun PostPage(page: CatalogPostPage, roomName: String, isCurrent: Boolean, isStarting: Boolean, eventSink: (SpiralCatalogPostEvent) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The post shrinks so the actions stay on the first screen, never below a smallest post; past that the page scrolls (iOS)
        val postHeight = (maxHeight - RESERVED_FOR_DETAILS).coerceAtLeast(SMALLEST_POST)
        // The actions held to the bottom of a page shorter than the screen
        val pageHeight = maxHeight
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = pageHeight)
                .padding(horizontal = CatalogCardMetrics.screenMargin, vertical = 12.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SpiralTryBanner()
                Post(page, isCurrent, Modifier.widthIn(max = postHeight * page.aspect.toFloat()).fillMaxWidth().aspectRatio(page.aspect.toFloat()))
                Details(page)
            }
            Box(Modifier.padding(top = 16.dp)) {
                Actions(page, roomName, isStarting, eventSink)
            }
        }
    }
}

/**
 * The post: the one in front plays, every other shows its still. A drag that starts on it is the post's, never a page turn (I7 § 1.4,
 * row 15): the post may be a board, a slider, a canvas.
 */
@Composable
private fun Post(page: CatalogPostPage, isCurrent: Boolean, modifier: Modifier = Modifier) {
    val still = rememberCatalogStill(page.item)
    val timeline = LocalSpiralPostTimeline.current
    val live = page.live
    Box(
        modifier
            .clip(RoundedCornerShape(SpiralRadius.bubble))
            .keepsDrags(),
    ) {
        if (isCurrent && live != null && timeline != null) {
            timeline.Post(live, Modifier.fillMaxSize(), onLongClick = null) { cover ->
                if (cover.isShown) CatalogStill(still, Modifier.fillMaxSize())
            }
        } else {
            CatalogStill(still, Modifier.fillMaxSize())
        }
    }
}

/**
 * A sideways drag of a finger that went down here is consumed here, after the post had it: the pager under it sees no drag to turn on. A
 * drag that is up or down once past the touch slop is left alone, so the page still scrolls under a large text size (as iOS, whose post
 * only keeps the pager's swipe).
 */
private fun Modifier.keepsDrags() = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var moved = Offset.Zero
        var isSideways: Boolean? = null
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { change ->
                if (isSideways == null) {
                    moved += change.positionChange()
                    if (moved.getDistance() > viewConfiguration.touchSlop) isSideways = abs(moved.x) > abs(moved.y)
                }
                if (isSideways == true && change.positionChange() != Offset.Zero) change.consume()
            }
        } while (event.changes.any { it.pressed })
    }
}

/** The template's one line, and its facts as chips that wrap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(page: CatalogPostPage) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text = page.item.description, style = ElementTheme.typography.fontBodyLgRegular, color = ElementTheme.colors.textPrimary)
        if (page.item.facts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                page.item.facts.forEach { FactChip(it) }
            }
        }
    }
}

@Composable
private fun FactChip(fact: SpiralCatalogFact) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Icon(fact.icon(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(16.dp))
        Text(text = stringResource(fact.text()), style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textPrimary)
    }
}

/** The action row (iOS `InteractivePostCatalogPostActions`): what the person's agent allows, with a quiet line under it where it says more. */
@Composable
private fun Actions(page: CatalogPostPage, roomName: String, isStarting: Boolean, eventSink: (SpiralCatalogPostEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        when (val choice = page.choice) {
            is CatalogChoice.Publish -> PublishRow(page, roomName, canChange = choice.canChange, isStarting = isStarting, eventSink)
            is CatalogChoice.FillIn -> {
                CatalogActionButton(
                    text = stringResource(SpiralStrings.screen_interactive_catalog_fill_in),
                    onClick = { eventSink(SpiralCatalogPostEvent.FillIn) },
                    isPrimary = true,
                    icon = painterResource(SpiralIcons.peek),
                    enabled = !isStarting,
                    showProgress = isStarting,
                    modifier = Modifier.fillMaxWidth(),
                )
                Caption(stringResource(SpiralStrings.screen_interactive_catalog_preview_asks, choice.ask), isNote = false)
            }
            CatalogChoice.CreateAgent -> {
                CatalogActionButton(
                    text = stringResource(SpiralStrings.screen_interactive_catalog_create_agent),
                    onClick = { eventSink(SpiralCatalogPostEvent.CreateAgent) },
                    isPrimary = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                Caption(stringResource(SpiralStrings.screen_interactive_catalog_agent_fills_hint))
            }
            CatalogChoice.AgentSettingUp -> {
                CatalogActionButton(
                    text = stringResource(SpiralStrings.screen_interactive_catalog_agent_setting_up_action),
                    onClick = {},
                    isPrimary = false,
                    enabled = false,
                    showProgress = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Caption(stringResource(SpiralStrings.screen_interactive_catalog_agent_setting_up))
            }
            is CatalogChoice.AgentUnknown -> {
                CatalogActionButton(
                    text = stringResource(CommonStrings.action_retry),
                    onClick = { eventSink(SpiralCatalogPostEvent.RetryAgents) },
                    isPrimary = false,
                    enabled = !choice.isReading,
                    showProgress = choice.isReading,
                    modifier = Modifier.fillMaxWidth(),
                )
                Caption(stringResource(SpiralStrings.screen_interactive_catalog_agent_unknown))
            }
        }
    }
}

/**
 * A template sent as it is: «Change with the agent» as the Peek in a circle, and a wide Send that names the room for a screen reader. At
 * large text sizes Send goes under the circle, at the page's width, so its word is never cut (iOS, the same).
 */
@Composable
private fun PublishRow(page: CatalogPostPage, roomName: String, canChange: Boolean, isStarting: Boolean, eventSink: (SpiralCatalogPostEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PublishActions(page, roomName, canChange, isStarting, eventSink)
    }
}

@Composable
private fun ColumnScope.PublishActions(
    page: CatalogPostPage,
    roomName: String,
    canChange: Boolean,
    isStarting: Boolean,
    eventSink: (SpiralCatalogPostEvent) -> Unit,
) {
    val send = page.send
    if (send == CatalogSend.Missing) {
        // The catalogue's own words for files that didn't come (iOS's catalogue error), and the person's way to try again
        Caption(stringResource(SpiralStrings.screen_interactive_catalog_error_hint))
        CatalogActionButton(
            text = stringResource(CommonStrings.action_retry),
            onClick = { eventSink(SpiralCatalogPostEvent.RetryFiles) },
            isPrimary = false,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (send == CatalogSend.TooLarge) {
        Text(
            text = stringResource(SpiralStrings.screen_room_interactive_post_too_large_to_send),
            style = ElementTheme.typography.fontBodySmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val sendButton = @Composable { modifier: Modifier ->
        val label = stringResource(SpiralStrings.a11y_interactive_post_send_to_chat, roomName)
        Button(
            text = stringResource(CommonStrings.action_send),
            onClick = { eventSink(SpiralCatalogPostEvent.Send(page.item.id)) },
            enabled = send == CatalogSend.Ready,
            leadingIcon = IconSource.Vector(CompoundIcons.Send()),
            modifier = modifier.semantics { contentDescription = label },
        )
    }
    val isLarge = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    if (isLarge) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (canChange) ChangeWithAgent(isStarting, eventSink)
            sendButton(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (canChange) ChangeWithAgent(isStarting, eventSink)
            sendButton(Modifier.weight(1f))
        }
    }
}

/** «Change with the agent»: the Peek in a circle, named for a screen reader; it spins, and takes no second tap, while the thread starts. */
@Composable
private fun ChangeWithAgent(isStarting: Boolean, eventSink: (SpiralCatalogPostEvent) -> Unit) {
    val label = stringResource(SpiralStrings.screen_interactive_catalog_change_with_agent)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .clickable(enabled = !isStarting, role = Role.Button) { eventSink(SpiralCatalogPostEvent.Change) }
            .semantics { contentDescription = label },
    ) {
        if (isStarting) {
            CircularProgressIndicator(color = ElementTheme.colors.iconPrimary, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
        } else {
            Icon(painterResource(SpiralIcons.peek), contentDescription = null, tint = ElementTheme.colors.iconPrimary, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
private fun Caption(text: String, isNote: Boolean = true) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodySmRegular,
        color = if (isNote) ElementTheme.colors.textSecondary else ElementTheme.colors.textPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SpiralCatalogFact.icon(): ImageVector = when (this) {
    SpiralCatalogFact.PlayersSolo -> CompoundIcons.User()
    SpiralCatalogFact.PlayersTwo, SpiralCatalogFact.PlayersGroup -> CompoundIcons.Group()
    SpiralCatalogFact.Sealed, SpiralCatalogFact.SealedTwo -> CompoundIcons.VisibilityOff()
    SpiralCatalogFact.Secret -> CompoundIcons.Lock()
    SpiralCatalogFact.Turns -> CompoundIcons.ReOrder()
    SpiralCatalogFact.Live -> CompoundIcons.Public()
    SpiralCatalogFact.SameForAll -> CompoundIcons.CheckCircle()
    SpiralCatalogFact.Score -> CompoundIcons.Chart()
    SpiralCatalogFact.Names -> CompoundIcons.UserProfile()
    SpiralCatalogFact.AgentFills -> CompoundIcons.Extensions()
    SpiralCatalogFact.Shown -> CompoundIcons.VisibilityOn()
    SpiralCatalogFact.Together -> CompoundIcons.Plus()
}

private fun SpiralCatalogFact.text(): Int = when (this) {
    SpiralCatalogFact.PlayersSolo -> SpiralStrings.screen_interactive_catalog_fact_players_solo
    SpiralCatalogFact.PlayersTwo -> SpiralStrings.screen_interactive_catalog_fact_players_two
    SpiralCatalogFact.PlayersGroup -> SpiralStrings.screen_interactive_catalog_fact_players_group
    SpiralCatalogFact.Sealed -> SpiralStrings.screen_interactive_catalog_fact_sealed
    SpiralCatalogFact.SealedTwo -> SpiralStrings.screen_interactive_catalog_fact_sealed_two
    SpiralCatalogFact.Secret -> SpiralStrings.screen_interactive_catalog_fact_secret
    SpiralCatalogFact.Turns -> SpiralStrings.screen_interactive_catalog_fact_turns
    SpiralCatalogFact.Live -> SpiralStrings.screen_interactive_catalog_fact_live
    SpiralCatalogFact.SameForAll -> SpiralStrings.screen_interactive_catalog_fact_same_for_all
    SpiralCatalogFact.Score -> SpiralStrings.screen_interactive_catalog_fact_score
    SpiralCatalogFact.Names -> SpiralStrings.screen_interactive_catalog_fact_names
    SpiralCatalogFact.AgentFills -> SpiralStrings.screen_interactive_catalog_fact_agent_fills
    SpiralCatalogFact.Shown -> SpiralStrings.screen_interactive_catalog_fact_shown
    SpiralCatalogFact.Together -> SpiralStrings.screen_interactive_catalog_fact_together
}

/** From this text size the actions stack (iOS: the accessibility sizes). */
private const val LARGE_TEXT_SCALE = 1.5f
private val RESERVED_FOR_DETAILS = 300.dp
private val SMALLEST_POST = 200.dp

@PreviewsDayNight
@Composable
internal fun SpiralCatalogPostViewPreview(@PreviewParameter(SpiralCatalogPostStatePreviewParam::class) state: SpiralCatalogPostState) = ElementPreview {
    SpiralCatalogPostView(state = state, onBack = {})
}
