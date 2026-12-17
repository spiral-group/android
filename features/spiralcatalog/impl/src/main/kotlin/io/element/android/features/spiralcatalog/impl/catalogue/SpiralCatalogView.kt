/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcatalog.impl.introduction.CatalogIntroductionView
import io.element.android.features.spiralcatalog.impl.slider.CatalogNewSlider
import io.element.android.features.spiralcatalog.impl.ui.CatalogCardMetrics
import io.element.android.features.spiralcatalog.impl.ui.CatalogChips
import io.element.android.features.spiralcatalog.impl.ui.CatalogGridRow
import io.element.android.features.spiralcatalog.impl.ui.CatalogShelf
import io.element.android.features.spiralcatalog.impl.ui.CatalogShelfSkeleton
import io.element.android.features.spiralcatalog.impl.ui.ChipTouchReach
import io.element.android.libraries.designsystem.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.SearchField
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlin.time.Duration.Companion.milliseconds

/**
 * The catalogue (I7 § 1.3; iOS `InteractivePostCatalogScreen`), on the chat's Mist: its title and one line, the search, the shelf chips,
 * then the «New» slider and the shelves, a chip's or a search's grid, or why there is nothing. ✕ closes it; «Yours» shows once the person
 * has an agent and has seen the introduction, which covers it on a first visit. The bar names the screen once the header's title has
 * scrolled under it.
 * A card, wherever it shows, opens its template's page ([onOpen]), which swipes through the shelf the template lives in, as iOS's
 * `homeSection` (I7b).
 */
@Composable
fun SpiralCatalogView(
    state: SpiralCatalogState,
    onClose: () -> Unit,
    onOpen: (SpiralCatalogItem) -> Unit,
    onYours: () -> Unit,
    onAgentMakes: (String) -> Unit,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val titleScroll = with(LocalDensity.current) { TITLE_SCROLL.roundToPx() }
    val isTitleUnderBar by remember(titleScroll) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > titleScroll }
    }
    Box(modifier.fillMaxSize()) {
        CatalogBackground()
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        if (isTitleUnderBar && !state.showsIntroduction) {
                            Text(stringResource(SpiralStrings.screen_interactive_catalog_title), maxLines = 1)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
                        }
                    },
                    actions = {
                        if (state.hasAgent && !state.showsIntroduction) {
                            TextButton(
                                text = stringResource(SpiralStrings.screen_interactive_catalog_mine),
                                leadingIcon = IconSource.Vector(CompoundIcons.History()),
                                onClick = onYours,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            },
        ) { padding ->
            if (state.showsIntroduction) {
                CatalogIntroductionView(
                    items = state.introduction,
                    onDone = { state.eventSink(SpiralCatalogEvent.SeeCatalogue) },
                    modifier = Modifier.padding(padding),
                )
            } else {
                BoxWithConstraints(Modifier.padding(padding)) {
                    val shelfSide = CatalogCardMetrics.shelfSide(maxWidth)
                    val gridSide = CatalogCardMetrics.gridSide(maxWidth)
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        item(key = "header") { Header(state, bottom = if (state.content.hasChips) 16.dp - ChipTouchReach else 16.dp) }
                        content(state, shelfSide = shelfSide, gridSide = gridSide, onOpen = onOpen, onAgentMakes = onAgentMakes, onUpdate = onUpdate)
                        item(key = "end") { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }
}

/** The chat's Mist, as the room draws it, so the catalogue reads as a part of the chat (I7 § 6). */
@Composable
private fun CatalogBackground() {
    Box(
        Modifier
            .fillMaxSize()
            .background(ElementTheme.colors.bgCanvasDefault)
    ) {
        Image(
            painter = painterResource(if (ElementTheme.isLightTheme) R.drawable.spiral_chat_background_light else R.drawable.spiral_chat_background_dark),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.BottomCenter,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The title, its line and the search, which hands each change to the presenter. */
@Composable
private fun Header(state: SpiralCatalogState, bottom: Dp) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(horizontal = CatalogCardMetrics.screenMargin).padding(bottom = bottom),
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_interactive_catalog_title),
            style = ElementTheme.typography.fontHeadingXlBold,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(SpiralStrings.screen_interactive_catalog_explanation),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
        val field = rememberTextFieldState(state.query)
        LaunchedEffect(field) {
            snapshotFlow { field.text.toString() }.drop(1).collect { state.eventSink(SpiralCatalogEvent.Search(it)) }
        }
        SearchField(
            state = field,
            placeholder = stringResource(SpiralStrings.screen_interactive_catalog_search_placeholder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
        )
    }
}

private fun LazyListScope.content(
    state: SpiralCatalogState,
    shelfSide: Dp,
    gridSide: Dp,
    onOpen: (SpiralCatalogItem) -> Unit,
    onAgentMakes: (String) -> Unit,
    onUpdate: () -> Unit,
) {
    when (val content = state.content) {
        CatalogContent.Loading -> item(key = "loading") { Loading(shelfSide) }
        CatalogContent.Failed -> item(key = "failed") {
            EmptyState(
                title = stringResource(SpiralStrings.screen_interactive_catalog_error_title),
                message = stringResource(SpiralStrings.screen_interactive_catalog_error_hint),
                action = stringResource(CommonStrings.action_retry),
                onAction = { state.eventSink(SpiralCatalogEvent.Retry) },
            )
        }
        CatalogContent.NeedsUpdate -> item(key = "update") {
            EmptyState(
                title = stringResource(SpiralStrings.spiral_app_needs_update),
                message = null,
                action = stringResource(SpiralStrings.screen_interactive_catalog_update_action),
                onAction = onUpdate,
            )
        }
        is CatalogContent.Shelves -> {
            chips(state)
            if (content.newItems.isNotEmpty()) {
                item(key = "new") { CatalogNewSlider(items = content.newItems, onOpen = onOpen, modifier = Modifier.padding(top = 8.dp - ChipTouchReach)) }
            }
            itemsIndexed(content.sections, key = { _, section -> "shelf-${section.id}" }) { index, section ->
                val isUnderChips = index == 0 && content.newItems.isEmpty()
                CatalogShelf(
                    section = section,
                    side = shelfSide,
                    onShowAll = { state.eventSink(SpiralCatalogEvent.SelectChip(section.id)) },
                    onOpen = onOpen,
                    modifier = Modifier.padding(top = if (isUnderChips) 24.dp - ChipTouchReach else 24.dp),
                )
            }
        }
        is CatalogContent.Grid -> {
            chips(state)
            itemsIndexed(content.items.chunked(2).map { it.toImmutableList() }, key = { _, row -> "row-${row.first().id}" }) { index, row ->
                CatalogGridRow(items = row, side = gridSide, onOpen = onOpen, modifier = Modifier.padding(top = if (index ==
                    0) {
                        12.dp - ChipTouchReach
                    } else {
                        12.dp
                    }))
            }
        }
        is CatalogContent.NoResults -> {
            chips(state)
            item(key = "none") {
                // Agents not known yet say nothing; a failed read says so and reads them again, never «no agent» (decision 129)
                val isFailedRead = content.agentUnknown == AgentUnknown.Failed
                EmptyState(
                    title = stringResource(SpiralStrings.screen_interactive_catalog_no_results_title),
                    message = when {
                        content.offersAgent || content.agentUnknown == AgentUnknown.Loading -> null
                        isFailedRead -> stringResource(SpiralStrings.screen_interactive_catalog_agent_unknown)
                        else -> stringResource(SpiralStrings.screen_interactive_catalog_no_results_hint)
                    },
                    action = when {
                        content.offersAgent -> stringResource(SpiralStrings.screen_interactive_catalog_agent_makes, content.query)
                        isFailedRead -> stringResource(CommonStrings.action_retry)
                        else -> null
                    },
                    onAction = { if (content.offersAgent) onAgentMakes(content.query) else state.eventSink(SpiralCatalogEvent.RetryAgents) },
                    icon = CompoundIcons.Search(),
                    top = 40.dp - ChipTouchReach,
                )
            }
        }
    }
}

private fun LazyListScope.chips(state: SpiralCatalogState) {
    item(key = "chips") {
        CatalogChips(
            chips = state.chips,
            selected = state.selectedChip,
            onSelect = { state.eventSink(SpiralCatalogEvent.SelectChip(it)) },
            modifier = Modifier.padding(horizontal = CatalogCardMetrics.screenMargin),
        )
    }
}

/**
 * The chips and two shelves before the catalogue comes, at the size they will have (I7 row 4): blank for a quarter second, so a quick
 * load shows no flash of grey, then the shapes. Read as «Loading».
 */
@Composable
private fun Loading(shelfSide: Dp) {
    // Previews draw the shapes at once
    val isPreview = LocalInspectionMode.current
    var isLate by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(SKELETON_AFTER)
        isLate = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    Column(
        modifier = Modifier
            .alpha(if (isLate) 1f else 0f)
            .semantics { contentDescription = loading },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = CatalogCardMetrics.screenMargin)) {
            repeat(3) {
                Box(
                    Modifier
                        .width(84.dp)
                        .heightIn(min = 36.dp)
                        .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(18.dp)) // raw: a chip's corners, iOS's 18 pt
                )
            }
        }
        repeat(2) { CatalogShelfSkeleton(side = shelfSide, cards = 3, modifier = Modifier.padding(top = 24.dp)) }
    }
}

/** Why there is nothing to show, and the one thing to do about it. */
@Composable
private fun EmptyState(
    title: String,
    message: String?,
    action: String?,
    onAction: () -> Unit,
    icon: ImageVector = CompoundIcons.Error(),
    top: Dp = 40.dp,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CatalogCardMetrics.screenMargin)
            .padding(top = top),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(32.dp),
        )
        Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium, color = ElementTheme.colors.textPrimary, textAlign = TextAlign.Center)
        if (message != null) {
            Text(text = message, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary, textAlign = TextAlign.Center)
        }
        if (action != null) WrappingButton(text = action, onClick = onAction, modifier = Modifier.padding(top = 8.dp))
    }
}

/** The empty state's one action, as the primary button looks, whose words wrap rather than cut: «The agent will make “…”» holds a search. */
@Composable
private fun WrappingButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(text = text, style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textOnSolidPrimary, textAlign = TextAlign.Center)
    }
}

/** How far the header scrolls before the title shows in the bar. */
private val TITLE_SCROLL = 40.dp // raw: iOS's 40 pt of header before the bar takes the title
private val SKELETON_AFTER = 250.milliseconds

@PreviewsDayNight
@Composable
internal fun SpiralCatalogViewPreview(@PreviewParameter(SpiralCatalogStatePreviewParam::class) state: SpiralCatalogState) = ElementPreview {
    SpiralCatalogView(state = state, onClose = {}, onOpen = {}, onYours = {}, onAgentMakes = {}, onUpdate = {})
}

/** The chips show under the header, whose gap below gives them their touch reach. */
private val CatalogContent.hasChips: Boolean
    get() = this is CatalogContent.Shelves || this is CatalogContent.Grid || this is CatalogContent.NoResults
