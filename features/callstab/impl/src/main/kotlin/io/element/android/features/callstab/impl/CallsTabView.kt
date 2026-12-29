/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsChips
import io.element.android.features.callstab.impl.list.CallRowActions
import io.element.android.features.callstab.impl.list.CallRowPlaceholders
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.list.CallsListView
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsResultsView
import io.element.android.features.callstab.impl.search.CallsSearchField
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.theme.aliasScreenTitle
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings

private const val RESULTS = "results"

/**
 * The root of the Calls tab: the calls, beside them Contacts, and the search over both.
 *
 * @param state the tab's.
 * @param scope the tab's.
 * @param onCallBack calls the row's person, voice or video as Rust says.
 * @param onOpenRunningCall opens the row's call, which goes on, when the person is in it here, else its chat.
 * @param onOpenChat opens the row's chat.
 * @param modifier the modifier of the page.
 */
@Composable
internal fun CallsTabView(
    state: CallsTabState,
    scope: HomeTabScope,
    onCallBack: (CallRowState, SpiralCall.Kind) -> Unit,
    onOpenRunningCall: (CallRowState) -> Unit,
    onOpenChat: (CallRowState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sides = rememberSaveableStateHolder()
    // The place in what was found is that search's: the next one begins at its top
    val isTabAsItWas = state.answer == CallsAnswer.None
    LaunchedEffect(isTabAsItWas) { if (isTabAsItWas) sides.removeState(RESULTS) }
    val search = state.search
    // Wins over Home's own Back to Chats; what was begun last ends first
    BackHandler(enabled = state.isSelecting || search != null) {
        state.eventSink(if (state.isSelecting) CallsTabEvent.EndSelection else CallsTabEvent.CloseSearch)
    }
    HomeTabPage(
        title = stringResource(if (state.isConnecting) SpiralStrings.screen_room_header_connecting else SpiralStrings.screen_home_tab_calls),
        scope = scope,
        modifier = modifier,
        // Said when it begins, as in Chats
        titleModifier = Modifier.semantics(mergeDescendants = true) { if (state.isConnecting) liveRegion = LiveRegionMode.Polite },
        titleReplacement = when {
            state.isSelecting -> {
                { SelectedCount(state.selectedCallCount) }
            }
            search != null -> {
                { CallsSearchField(search, onClear = { state.eventSink(CallsTabEvent.ClearSearch) }) }
            }
            else -> null
        },
        navigationIcon = {
            when {
                state.isSelecting -> IconButton(onClick = { state.eventSink(CallsTabEvent.EndSelection) }) {
                    Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_cancel))
                }
                search != null -> BackButton(onClick = { state.eventSink(CallsTabEvent.CloseSearch) })
            }
        },
        actions = {
            when {
                state.isSelecting -> IconButton(onClick = { state.eventSink(CallsTabEvent.AskToDeleteSelected) }) {
                    Icon(imageVector = CompoundIcons.Delete(), contentDescription = stringResource(CommonStrings.action_delete))
                }
                search == null -> IconButton(onClick = { state.eventSink(CallsTabEvent.OpenSearch) }) {
                    Icon(imageVector = CompoundIcons.Search(), contentDescription = stringResource(CommonStrings.action_search))
                }
            }
        },
        belowTitle = if (isTabAsItWas) {
            {
                CallsChips(
                    chosen = state.chip,
                    onChoose = { state.eventSink(CallsTabEvent.Choose(it)) },
                    hasContacts = state.hasContacts,
                    // They step aside while calls are being chosen, and before a search's first letter; their room stays, so that no row moves
                    isShown = !state.isSelecting && search == null,
                )
            }
        } else {
            null
        },
    ) { contentPadding ->
        val actions = remember(onCallBack, onOpenRunningCall, onOpenChat) { CallRowActions(onCallBack, onOpenRunningCall, onOpenChat) }
        // Each side comes back where it was left, from the search too
        when (val answer = state.answer) {
            CallsAnswer.None -> if (state.chip == CallsChip.Contacts) {
                sides.SaveableStateProvider("contacts") { state.contacts?.Content(scope, contentPadding, Modifier.fillMaxSize()) }
            } else {
                sides.SaveableStateProvider("calls") { CallsSide(state, scope, actions, contentPadding) }
            }
            CallsAnswer.Pending -> Unit
            is CallsAnswer.Results -> sides.SaveableStateProvider(RESULTS) {
                CallsResultsView(answer.results, state, scope, actions, contentPadding)
            }
        }
    }
    state.contacts?.Overlay(scope)
    CallsDialogs(state)
}

@Composable
private fun CallsSide(
    state: CallsTabState,
    scope: HomeTabScope,
    actions: CallRowActions,
    contentPadding: PaddingValues,
) {
    when (val content = state.content) {
        CallsContent.Waiting -> Unit
        CallsContent.Placeholders -> CallRowPlaceholders(contentPadding = contentPadding)
        is CallsContent.Empty -> CallsEmptyView(
            reason = content.reason,
            onFindSomeoneClick = { state.eventSink(CallsTabEvent.Choose(CallsChip.Contacts)) }.takeIf { state.hasContacts },
            contentPadding = contentPadding,
        )
        is CallsContent.Rows -> CallsListView(
            content = content,
            state = state,
            scope = scope,
            actions = actions,
            contentPadding = contentPadding,
        )
    }
}

/** As a page's title, smaller than the tab's own, which is the name of a place. */
@Composable
private fun SelectedCount(count: Int) {
    Text(
        modifier = Modifier.semantics {
            heading()
            // Said when it begins, and as it changes
            liveRegion = LiveRegionMode.Polite
        },
        text = pluralStringResource(CommonPlurals.common_selected_count, count, count),
        style = ElementTheme.typography.aliasScreenTitle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun CallsDialogs(state: CallsTabState) {
    state.deletion?.let { deletion ->
        val count = deletion.callIds.size
        ConfirmationDialog(
            title = if (count == 1) {
                stringResource(SpiralStrings.screen_calls_delete_title)
            } else {
                pluralStringResource(SpiralPlurals.screen_calls_delete_several_title, count, count)
            },
            content = stringResource(if (count == 1) SpiralStrings.screen_calls_delete_message else SpiralStrings.screen_calls_delete_several_message),
            submitText = stringResource(CommonStrings.action_delete),
            destructiveSubmit = true,
            onSubmitClick = { state.eventSink(CallsTabEvent.ConfirmDeletion) },
            onDismiss = { state.eventSink(CallsTabEvent.DismissDeletion) },
        )
    }
    if (state.hasDeleteFailed) {
        ErrorDialog(
            content = stringResource(SpiralStrings.screen_calls_delete_failed),
            onSubmit = { state.eventSink(CallsTabEvent.DismissDeleteFailure) },
        )
    }
}
