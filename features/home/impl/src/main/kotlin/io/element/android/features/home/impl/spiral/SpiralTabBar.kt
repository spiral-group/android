/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.R
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.libraries.designsystem.atomic.atoms.CounterAtom
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.tooltip.PlainTooltip
import io.element.android.libraries.designsystem.components.tooltip.TooltipBox
import io.element.android.libraries.designsystem.icons.CompoundDrawables
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralIcons
import io.element.android.libraries.designsystem.theme.components.FloatingActionButton
import io.element.android.libraries.designsystem.theme.components.HorizontalFloatingToolbar
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import kotlin.math.floor
import androidx.compose.material3.R as M3R

private val itemHeight = 48.dp
private val itemContainerHeight = 40.dp
private val iconSize = 24.dp
private val avatarRingDiameter = 26.dp
private val avatarRingWidth = 2.25.dp
private const val MAX_BADGE_FONT_SCALE = 1.3f
private val avatarDiameter = avatarRingDiameter - avatarRingWidth * 2

/** The height of Element's toolbar with a button, whatever the tab, so that the bar never moves up or down. */
private val barHeight = 80.dp

/** Element's toolbar has the same. */
private val fabGap = 8.dp
private const val FAB_ENTER_MILLIS = 250
private const val FAB_EXIT_MILLIS = 200
private const val FAB_SMALL_SCALE = 0.6f

private val fabDiameter = 56.dp

/**
 * How close the tabs stand. The bar has the design's gaps where they fit; else no gaps, then narrower tabs, down to what a finger
 * needs. With five tabs the button makes that so on a phone of 360 dp, and the bar without it keeps the gaps. A badge has no part in it.
 */
@Immutable
internal data class TabBarSpacing(
    val itemWidth: Dp,
    val gap: Dp,
    /** Before the first tab and after the last one, in the bar. */
    val edge: Dp,
) {
    companion object {
        private val designWidth = 56.dp
        private val minWidth = 48.dp

        fun of(screenWidth: Dp, tabCount: Int, hasFab: Boolean): TabBarSpacing {
            val barWidth = screenWidth - if (hasFab) fabGap + fabDiameter else 0.dp
            val design = TabBarSpacing(itemWidth = designWidth, gap = 4.dp, edge = 12.dp)
            if (design.width(tabCount) + 20.dp <= barWidth) return design
            // 8 dp of the screen on each side; whole, so that no rounding takes them
            val fitting = floor((barWidth - 16.dp - 16.dp).value / tabCount).dp
            return if (fitting >= minWidth) {
                TabBarSpacing(itemWidth = fitting.coerceAtMost(designWidth), gap = 0.dp, edge = 8.dp)
            } else {
                TabBarSpacing(itemWidth = minWidth, gap = 0.dp, edge = 4.dp)
            }
        }
    }

    fun width(tabCount: Int): Dp = itemWidth * tabCount + gap * (tabCount - 1) + edge * 2
}

/**
 * The floating bar of Home (AD20): Element's floating toolbar with Spiral's tabs, and the selected tab's button beside it.
 */
@Composable
internal fun SpiralTabBar(
    tabs: ImmutableList<HomeTabItem>,
    selectedTab: HomeTab,
    currentUser: MatrixUser,
    onTabClick: (HomeTab) -> Unit,
    onFabClick: (HomeTabFab) -> Unit,
    modifier: Modifier = Modifier,
    forceRenderingTooltip: Boolean = false,
) {
    BoxWithConstraints(
        modifier = modifier
            .heightIn(min = barHeight)
            .semantics { isTraversalGroup = true },
        contentAlignment = Alignment.Center,
    ) {
        val fab = tabs.find { it.tab == selectedTab }?.fab
        val spacing = animateTabBarSpacing(TabBarSpacing.of(screenWidth = maxWidth, tabCount = tabs.size, hasFab = fab != null), hasFab = fab != null)
        // Not the toolbar's own place for a button: it is another layout, so the bar would jump when the button comes and goes. Here
        // the row stays centred while the button's width grows and shrinks, and the bar slides.
        Row(verticalAlignment = Alignment.CenterVertically) {
            HorizontalFloatingToolbar(
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                TabsRow(
                    spacing = spacing,
                    modifier = Modifier.selectableGroup(),
                ) {
                    tabs.forEach { item ->
                        SpiralTabBarItem(
                            item = item,
                            width = { spacing().itemWidth },
                            isSelected = item.tab == selectedTab,
                            onClick = { onTabClick(item.tab) },
                            forceRenderingTooltip = forceRenderingTooltip,
                        ) { tint ->
                            val icon = item.tab.icon
                            if (icon == null) {
                                TabAvatar(user = currentUser, tint = tint)
                            } else {
                                Icon(
                                    painter = painterResource(icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(iconSize),
                                    tint = tint,
                                )
                            }
                        }
                    }
                }
            }
            SpiralTabBarFab(
                fab = fab,
                onClick = onFabClick,
            )
        }
    }
}

/** The tabs come closer and apart with the button, in its time. Read as the bar is laid out, so that nothing is composed for it. */
@Composable
private fun animateTabBarSpacing(target: TabBarSpacing, hasFab: Boolean): () -> TabBarSpacing {
    val spec = tween<Dp>(if (hasFab) FAB_ENTER_MILLIS else FAB_EXIT_MILLIS)
    val itemWidth = animateDpAsState(target.itemWidth, spec, label = "itemWidth")
    val gap = animateDpAsState(target.gap, spec, label = "gap")
    val edge = animateDpAsState(target.edge, spec, label = "edge")
    return remember { { TabBarSpacing(itemWidth = itemWidth.value, gap = gap.value, edge = edge.value) } }
}

/** The tabs, each placed from the bar's start: in a row the rounding of every width and gap would add up, and the bar tremble as it slides. */
@Composable
private fun TabsRow(
    spacing: () -> TabBarSpacing,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val current = spacing()
        layout(width = current.width(placeables.size).roundToPx(), height = placeables.maxOfOrNull { it.height } ?: 0) {
            placeables.forEachIndexed { index, tab ->
                tab.placeRelative(x = (current.edge + (current.itemWidth + current.gap) * index).roundToPx(), y = 0)
            }
        }
    }
}

/**
 * The button of the selected tab, which makes room for itself and gives it back. With the system's animations off (duration scale 0)
 * Compose ends the animation at once.
 */
@Composable
private fun RowScope.SpiralTabBarFab(
    fab: HomeTabFab?,
    onClick: (HomeTabFab) -> Unit,
) {
    val transition = updateTransition(targetState = fab, label = "fab")
    transition.AnimatedVisibility(
        visible = { it != null },
        enter = expandHorizontally(tween(FAB_ENTER_MILLIS), expandFrom = Alignment.Start, clip = false) +
            fadeIn(tween(FAB_ENTER_MILLIS)) +
            scaleIn(tween(FAB_ENTER_MILLIS), initialScale = FAB_SMALL_SCALE),
        exit = shrinkHorizontally(tween(FAB_EXIT_MILLIS), shrinkTowards = Alignment.Start, clip = false) +
            fadeOut(tween(FAB_EXIT_MILLIS)) +
            scaleOut(tween(FAB_EXIT_MILLIS), targetScale = FAB_SMALL_SCALE),
    ) {
        // While it leaves, it is the last tab's button to look at, and no button to tap or to read
        val drawnFab = transition.targetState ?: transition.currentState ?: return@AnimatedVisibility
        Box(
            modifier = Modifier
                .padding(start = fabGap)
                .then(if (transition.targetState == null) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            FloatingActionButton(onClick = { transition.targetState?.let(onClick) }) {
                Icon(
                    painter = painterResource(drawnFab.icon),
                    contentDescription = stringResource(drawnFab.label),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpiralTabBarItem(
    item: HomeTabItem,
    width: () -> Dp,
    isSelected: Boolean,
    onClick: () -> Unit,
    forceRenderingTooltip: Boolean,
    icon: @Composable (tint: Color) -> Unit,
) {
    val label = stringResource(item.tab.label)
    val interactionSource = remember { MutableInteractionSource() }
    val tooltipState = rememberTooltipState(initialIsVisible = forceRenderingTooltip)
    val scope = rememberCoroutineScope()
    // Whether the tooltip shows because the tab has the keyboard's focus, so that only that one leaves with the focus
    var shownForFocus by remember { mutableStateOf(false) }
    // A mouse over the tab shows the name until it leaves, as Material's anchor did
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    LaunchedEffect(isHovered) {
        // Leaving cancels the showing, which hides the tooltip
        if (isHovered) tooltipState.show(MutatePriority.UserInput)
    }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = tooltipState,
        // The tab shows its tooltip itself, on a long press, the keyboard's focus or a mouse over it. Material's own input would put
        // an unlabelled long-click node around the tab, which a screen reader stops on as well, or, around a tab that is its
        // anchor, see none of the tab's focus.
        enableUserInput = false,
    ) {
        BadgedBox(
            badge = {
                if (item.badgeCount > 0) {
                    TabBadge(count = item.badgeCount, itemWidth = width)
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .tabWidth(width)
                    .height(itemHeight)
                    .hoverable(hoverSource)
                    .semantics { testTagsAsResourceId = true }
                    .testTag(item.tab.testTag)
                    // Before the tab's focus target, so that they see its focus: the keyboard's focus shows the name, Esc hides it
                    .onFocusChanged { focus ->
                        if (focus.isFocused) {
                            shownForFocus = true
                            scope.launch { tooltipState.show(MutatePriority.PreventUserInput) }
                        } else if (shownForFocus) {
                            shownForFocus = false
                            tooltipState.dismiss()
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        val dismisses = event.key == Key.Escape && tooltipState.isVisible
                        if (dismisses) tooltipState.dismiss()
                        dismisses
                    }
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Tab,
                        onLongClickLabel = stringResource(M3R.string.m3c_tooltip_long_press_label),
                        onLongClick = { scope.launch { tooltipState.show() } },
                        onClick = onClick,
                    )
                    .semantics {
                        selected = isSelected
                        contentDescription = label
                        if (item.badgeCount > 0) {
                            stateDescription = item.badgeCount.toString()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemContainerHeight)
                        .clip(CircleShape)
                        .background(if (isSelected) ElementTheme.colors.bgCanvasDefault else Color.Transparent)
                        .indication(interactionSource, ripple()),
                    contentAlignment = Alignment.Center,
                ) {
                    icon(if (isSelected) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconSecondary)
                }
            }
        }
    }
}

/**
 * Over the corner of the icon, outward enough to leave the glyph in sight (AD61). It does not outgrow the bar, whose height is fixed; a
 * screen reader has the number from the tab.
 */
@Composable
private fun TabBadge(count: Int, itemWidth: () -> Dp) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density = density.density, fontScale = density.fontScale.coerceAtMost(MAX_BADGE_FONT_SCALE)),
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(x = (16.dp - itemWidth() / 2).roundToPx(), y = 6.dp.roundToPx()) }
                .clearAndSetSemantics { testTag = TAB_BADGE_TEST_TAG },
        ) {
            // "99+" has no letter that would tell its direction
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                CounterAtom(
                    count = count,
                    containerColor = ElementTheme.colors.bgAccentRest,
                    contentColor = Color.White, // raw: white on the accent, in both themes
                    textStyle = ElementTheme.typography.fontBodySmMedium,
                )
            }
        }
    }
}

/** A width that is read as the tab is laid out. */
private fun Modifier.tabWidth(width: () -> Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = width().roundToPx(), maxWidth = width().roundToPx()))
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}

/** The person's avatar, always in a ring of the glyphs' lighter layer (decision 399). */
@Composable
private fun TabAvatar(
    user: MatrixUser,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(avatarRingDiameter)
            .border(width = avatarRingWidth, color = tint.copy(alpha = SpiralIcons.LIGHTER_LAYER_ALPHA), shape = CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Avatar(
            avatarData = user.getAvatarData(AvatarSize.CurrentUserTopBar),
            avatarType = AvatarType.User,
            forcedAvatarSize = avatarDiameter,
        )
    }
}

private val HomeTab.label: Int
    @StringRes get() = when (this) {
        HomeTab.Chats -> R.string.screen_home_tab_chats
        HomeTab.Feed -> SpiralStrings.screen_home_tab_feed
        HomeTab.Calls -> SpiralStrings.screen_home_tab_calls
        HomeTab.Agents -> SpiralStrings.screen_home_tab_agents
        HomeTab.Settings -> CommonStrings.common_settings
    }

/** Null for the person's avatar. */
private val HomeTab.icon: Int?
    @DrawableRes get() = when (this) {
        HomeTab.Chats -> SpiralIcons.chats
        HomeTab.Feed -> SpiralIcons.feed
        HomeTab.Calls -> SpiralIcons.calls
        HomeTab.Agents -> SpiralIcons.peekLayers
        HomeTab.Settings -> null
    }

internal const val TAB_BADGE_TEST_TAG = "home_tab_badge"

internal val HomeTab.testTag: String
    get() = "home_tab_${name.lowercase()}"

internal fun aHomeTabItem(
    tab: HomeTab,
    badgeCount: Int = 0,
    fab: HomeTabFab? = when (tab) {
        HomeTab.Chats,
        HomeTab.Feed -> HomeTabFab(
            icon = CompoundDrawables.ic_compound_plus,
            label = CommonStrings.action_start_chat,
            route = HomeRoute.StartChat,
        )
        HomeTab.Calls,
        HomeTab.Agents,
        HomeTab.Settings -> null
    },
) = HomeTabItem(
    tab = tab,
    badgeCount = badgeCount,
    fab = fab,
)

internal fun aHomeTabItemList(
    tabs: List<HomeTab> = HomeTab.entries,
    badgeCount: Int = 0,
) = tabs.map { aHomeTabItem(tab = it, badgeCount = badgeCount) }.toImmutableList()

@PreviewsDayNight
@Composable
internal fun SpiralTabBarPreview() = ElementPreview {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HomeTab.entries.forEach { tab ->
            ContentToPreview(selectedTab = tab)
        }
        ContentToPreview(tabs = aHomeTabItemList(listOf(HomeTab.Chats, HomeTab.Settings)))
        ContentToPreview(tabs = aHomeTabItemList(listOf(HomeTab.Chats, HomeTab.Settings)), selectedTab = HomeTab.Settings)
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralTabBarBadgesPreview() = ElementPreview {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        listOf(1, 99, 100).forEach { count ->
            ContentToPreview(tabs = aHomeTabItemList(badgeCount = count))
        }
    }
}

@Preview(widthDp = 420, heightDp = 400)
@Composable
internal fun SpiralTabBarWidthsPreview() = ElementPreview {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf(320, 344, 360, 411).forEach { width ->
            Box(
                modifier = Modifier
                    .width(width.dp)
                    .background(ElementTheme.colors.bgSubtlePrimary),
                contentAlignment = Alignment.Center,
            ) {
                ContentToPreview(tabs = aHomeTabItemList(badgeCount = 3))
            }
        }
    }
}

@Preview(fontScale = 2f)
@Composable
internal fun SpiralTabBarLargeFontPreview() = ElementPreview {
    ContentToPreview(tabs = aHomeTabItemList(badgeCount = 100))
}

@PreviewsDayNight
@Composable
internal fun SpiralTabBarTooltipPreview() = ElementPreview {
    Box(modifier = Modifier.padding(32.dp)) {
        ContentToPreview(forceRenderingTooltip = true)
    }
}

@Preview
@Composable
internal fun SpiralTabBarRtlPreview() = ElementPreview {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ContentToPreview(tabs = aHomeTabItemList(badgeCount = 3))
    }
}

@Composable
private fun ContentToPreview(
    tabs: ImmutableList<HomeTabItem> = aHomeTabItemList(),
    selectedTab: HomeTab = HomeTab.Chats,
    forceRenderingTooltip: Boolean = false,
) {
    SpiralTabBar(
        tabs = tabs,
        selectedTab = selectedTab,
        currentUser = aMatrixUser(),
        onTabClick = {},
        onFabClick = {},
        forceRenderingTooltip = forceRenderingTooltip,
    )
}
