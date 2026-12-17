/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.slider

import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.spiralcatalog.impl.ui.CatalogCardMetrics
import io.element.android.features.spiralcatalog.impl.ui.CatalogChevron
import io.element.android.features.spiralcatalog.impl.ui.CatalogStill
import io.element.android.features.spiralcatalog.impl.ui.LARGE_FONT_SCALE
import io.element.android.features.spiralcatalog.impl.ui.rememberCatalogStill
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay

/**
 * The «New» slider over the shelves (I7 § 1.3; iOS `InteractivePostCatalogNewSlider`): one card per new template, moving on by itself every
 * five seconds only while it is on screen, scrolled into view, the screen resumed, and no TalkBack, animations off or finger on it; a
 * swipe or a dot pauses it ten seconds. It loops; one card has no dots. [CatalogNewSliderModel] decides when; this draws it.
 */
@Composable
fun CatalogNewSlider(
    items: ImmutableList<SpiralCatalogItem>,
    onOpen: (SpiralCatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPreview = LocalInspectionMode.current
    // The pager's page is saved state, the model isn't: back on screen, the model starts on the card the pager kept
    val pager = rememberPagerState { items.size }
    val model = remember {
        CatalogNewSliderModel(items.map { it.id }, autoAdvances = !isPreview, startId = items.getOrNull(pager.currentPage)?.id)
    }
    LaunchedEffect(items) { model.update(items.map { it.id }) }
    val byId = remember(items) { items.associateBy { it.id } }

    TrackWatchers(model, pager)
    val schedule = model.schedule
    LaunchedEffect(schedule) {
        schedule ?: return@LaunchedEffect
        delay(schedule.delay)
        model.timerFired()
    }
    // The model's card is the pager's: a timer, a dot or TalkBack moves the pager; a swipe that settles tells the model
    LaunchedEffect(model.currentId) {
        val index = model.ids.indexOf(model.currentId)
        if (index >= 0 && index != pager.currentPage) {
            if (model.isAnimationsOff) pager.scrollToPage(index) else pager.animateScrollToPage(index)
        }
    }
    LaunchedEffect(pager.settledPage) {
        model.ids.getOrNull(pager.settledPage)?.takeIf { it != model.currentId }?.let(model::show)
    }

    val tryWords = stringResource(SpiralStrings.screen_interactive_catalog_try)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier.fillMaxWidth()) {
        // TalkBack pages it with the pager's own scroll actions, which the settled page above hands to the model
        HorizontalPager(
            state = pager,
            pageSpacing = CatalogCardMetrics.spacing,
            contentPadding = PaddingValues(horizontal = CatalogCardMetrics.screenMargin),
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .onGloballyPositioned { coordinates ->
                    val height = coordinates.size.height
                    model.isScrolledIntoView = height > 0 && coordinates.boundsInWindow().height >= height / 2f
                }
                .pointerInput(model) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        model.setTouching(true, CatalogNewSliderModel.Touch.Press)
                        waitForUpOrCancellation(PointerEventPass.Initial)
                        model.setTouching(false, CatalogNewSliderModel.Touch.Press)
                    }
                },
        ) { page ->
            val item = model.ids.getOrNull(page)?.let(byId::get) ?: return@HorizontalPager
            NewCard(item = item, tryWords = tryWords, onClick = { onOpen(item) })
        }
        if (model.isSlider) Dots(model)
    }
}

/** The node's lifecycle, TalkBack and the animator scale, followed while the slider shows; and a drag of the pager, until it settles. */
@Composable
private fun TrackWatchers(model: CatalogNewSliderModel, pager: PagerState) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(lifecycleState) { model.isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) }
    val isDragged by pager.interactionSource.collectIsDraggedAsState()
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(isDragged, pager.isScrollInProgress) {
        if (isDragged) {
            isDragging = true
        } else if (!pager.isScrollInProgress) {
            isDragging = false
        }
        model.setTouching(isDragging, CatalogNewSliderModel.Touch.Drag)
    }
    val context = LocalContext.current
    DisposableEffect(context) {
        val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { model.isScreenReaderOn = it }
        model.isScreenReaderOn = accessibility?.isTouchExplorationEnabled == true
        accessibility?.addTouchExplorationStateChangeListener(listener)
        model.isAnimationsOff = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        onDispose { accessibility?.removeTouchExplorationStateChangeListener(listener) }
    }
}

/**
 * A new template's card (iOS `InteractivePostCatalogNewCard`): its 104 dp still, NEW, its name and line, and «Try it ›». As tall at a size
 * whatever its words, so the slider never changes height as it moves; larger text gives it more lines, not a clip.
 */
@Composable
private fun NewCard(item: SpiralCatalogItem, tryWords: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(SpiralRadius.bubble)
    val isLarge = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val titleLines = if (isLarge) 4 else 2
    val label = stringResource(SpiralStrings.a11y_interactive_catalog_new, item.title)
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        // At large sizes the words outgrow the still: it stays at the top beside its name
        verticalAlignment = if (isLarge) Alignment.Top else Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 2.dp, shape = shape)
            .background(ElementTheme.spiralColors.chatBackgroundSurface, shape)
            .clip(shape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "$label, ${item.description}"
                role = Role.Button
                onClick(label = tryWords) {
                    onClick()
                    true
                }
            }
            .padding(8.dp),
    ) {
        CatalogStill(rememberCatalogStill(item), Modifier.size(STILL_SIDE).clip(RoundedCornerShape(CatalogCardMetrics.stillRadius)))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(SpiralStrings.screen_interactive_catalog_new_badge).uppercase(LocalConfiguration.current.locales[0]),
                style = ElementTheme.typography.fontBodyXsMedium,
                color = ElementTheme.colors.textActionAccent,
            )
            Text(
                text = item.title,
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = titleLines,
                minLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.description,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = tryWords, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textActionAccent)
                CatalogChevron(tint = ElementTheme.colors.textActionAccent, size = 16.dp)
            }
        }
    }
}

/**
 * 7 dp dots 16 dp apart, as iOS draws them. They are one touch strip 48 dp tall that reaches a dot's pitch past the end dots, so it is
 * never narrower than 48 dp: a tap picks the dot nearest it. The current one is the accent. TalkBack pages the pager itself, so they are
 * not read.
 */
@Composable
private fun Dots(model: CatalogNewSliderModel) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ids = model.ids
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {},
    ) {
        Row(
            modifier = Modifier
                .pointerInput(ids, isRtl) {
                    val pitch = DOT_PITCH.toPx()
                    detectTapGestures { offset ->
                        val index = ((offset.x - pitch) / pitch).toInt().coerceIn(0, ids.lastIndex)
                        ids.getOrNull(if (isRtl) ids.lastIndex - index else index)?.let(model::show)
                    }
                }
                .padding(horizontal = DOT_PITCH),
        ) {
            ids.forEach { id ->
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(width = DOT_PITCH, height = 48.dp)) {
                    val color = if (id == model.currentId) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconQuaternary
                    Box(Modifier.size(7.dp).background(color, CircleShape))
                }
            }
        }
    }
}

/** From one dot's centre to the next. */
private val DOT_PITCH = 16.dp

private val STILL_SIDE = 104.dp
