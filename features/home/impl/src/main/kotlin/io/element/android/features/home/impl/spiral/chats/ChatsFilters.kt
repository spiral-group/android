/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.features.home.impl.filters.RoomListFiltersEvent
import io.element.android.features.home.impl.filters.RoomListFiltersState
import io.element.android.features.home.impl.filters.aRoomListFiltersState
import io.element.android.features.home.impl.filters.selection.FilterSelectionState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.spiral.strings.SpiralStrings

/** The order of the menu and of the filters in use, whatever was chosen first. */
private val filterOrder = listOf(
    RoomListFilter.Unread,
    RoomListFilter.Favourites,
    RoomListFilter.People,
    RoomListFilter.Rooms,
    RoomListFilter.Invites,
)

/**
 * The filter's button in the bar, with its menu (decision 333), in place of Element's row of chips (AD32).
 *
 * @param state the filters.
 * @param isShown false keeps the place, so that the search beside it doesn't move when the list comes.
 * @param modifier the modifier of the button.
 */
@Composable
internal fun ChatsFilterMenuButton(
    state: RoomListFiltersState,
    isShown: Boolean,
    modifier: Modifier = Modifier,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    val filtersInUse = state.selectedInOrder().map { stringResource(it.stringResource) }.joinToString()
    Box(modifier = modifier) {
        IconButton(
            onClick = { isMenuOpen = true },
            enabled = isShown,
            modifier = if (isShown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
        ) {
            FilterIcon(filtersInUse = filtersInUse)
        }
        DropdownMenu(
            expanded = isMenuOpen && isShown,
            onDismissRequest = { isMenuOpen = false },
        ) {
            ChatsFilterMenuItems(state = state)
        }
    }
}

/** Filled while a filter is on. */
@Composable
private fun FilterIcon(filtersInUse: String) {
    val label = stringResource(SpiralStrings.screen_roomlist_filter_menu_title)
    val isFiltering = filtersInUse.isNotEmpty()
    Box(
        modifier = Modifier
            .size(32.dp)
            .then(if (isFiltering) Modifier.background(ElementTheme.colors.bgAccentRest, CircleShape) else Modifier)
            .semantics {
                contentDescription = label
                if (isFiltering) {
                    stateDescription = filtersInUse
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            modifier = Modifier.size(if (isFiltering) 20.dp else 24.dp),
            imageVector = CompoundIcons.Filter(),
            contentDescription = null,
            tint = if (isFiltering) ElementTheme.colors.iconOnSolidPrimary else ElementTheme.colors.iconPrimary,
        )
    }
}

/** Every filter keeps its place; one that cannot go with a chosen one can't be chosen. */
@Composable
private fun ChatsFilterMenuItems(state: RoomListFiltersState) {
    Text(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { heading() },
        text = stringResource(SpiralStrings.screen_roomlist_filter_menu_title),
        style = ElementTheme.typography.fontBodySmMedium,
        color = ElementTheme.colors.textSecondary,
    )
    val selected = state.selectedFilters()
    val available = state.filterSelectionStates.map { it.filter }
    filterOrder.forEach { filter ->
        val isSelected = filter in selected
        DropdownMenuItem(
            modifier = Modifier.semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(isSelected)
            },
            text = { Text(text = stringResource(filter.stringResource)) },
            onClick = { state.eventSink(RoomListFiltersEvent.ToggleFilter(filter)) },
            enabled = filter in available,
            trailingIcon = {
                // Keeps its place, so that the menu keeps its width
                Icon(
                    modifier = Modifier.alpha(if (isSelected) 1f else 0f),
                    imageVector = CompoundIcons.Check(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconAccentPrimary,
                )
            },
        )
    }
}

/** The filters in use, under the title, each with a way to remove it. */
@Composable
internal fun ChatsFilterTokens(
    state: RoomListFiltersState,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        state.selectedInOrder().forEach { filter ->
            FilterToken(
                name = stringResource(filter.stringResource),
                onRemoveClick = { state.eventSink(RoomListFiltersEvent.ToggleFilter(filter)) },
            )
        }
        TextButton(
            text = stringResource(R.string.screen_roomlist_clear_filters),
            size = ButtonSize.Small,
            onClick = { state.eventSink(RoomListFiltersEvent.ClearSelectedFilters) },
        )
    }
}

@Composable
private fun FilterToken(
    name: String,
    onRemoveClick: () -> Unit,
) {
    val label = stringResource(SpiralStrings.a11y_roomlist_remove_filter, name)
    Box(
        // The token is lower than what a finger needs
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onRemoveClick)
            .clearAndSetSemantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .background(ElementTheme.colors.bgBadgeAccent, CircleShape)
                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = name,
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textBadgeAccent,
            )
            Icon(
                modifier = Modifier.size(16.dp),
                imageVector = CompoundIcons.Close(),
                contentDescription = null,
                tint = ElementTheme.colors.textBadgeAccent,
            )
        }
    }
}

private fun RoomListFiltersState.selectedInOrder(): List<RoomListFilter> {
    val selected = selectedFilters()
    return filterOrder.filter { it in selected }
}

@PreviewsDayNight
@Composable
internal fun ChatsFilterMenuItemsPreview() = ElementPreview {
    Column {
        ChatsFilterMenuItems(state = aFilteredState(RoomListFilter.People))
    }
}

@PreviewsDayNight
@Composable
internal fun ChatsFilterTokensPreview() = ElementPreview {
    ChatsFilterTokens(state = aFilteredState(RoomListFilter.People, RoomListFilter.Unread))
}

@PreviewsDayNight
@Composable
internal fun ChatsFilterMenuButtonPreview() = ElementPreview {
    Row {
        ChatsFilterMenuButton(state = aRoomListFiltersState(), isShown = true)
        ChatsFilterMenuButton(state = aFilteredState(RoomListFilter.Unread), isShown = true)
    }
}

private fun aFilteredState(vararg filters: RoomListFilter) = aRoomListFiltersState(
    filterSelectionStates = RoomListFilter.entries
        .filter { filter -> filters.none { filter in it.incompatibleFilters } }
        .map { FilterSelectionState(it, isSelected = it in filters) },
)
