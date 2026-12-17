/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabReselectionEffect
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

private const val SCROLL_WITHOUT_ANIMATION_FROM = 10

/** The root of the Chats tab, under Spiral's bar, without Element's filter chips (AD32). */
@Composable
internal fun ChatsTab(
    state: ChatsState,
    scope: HomeTabScope,
    navigation: ChatsNavigation,
    onSearchClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lazyListState = rememberLazyListState()
    HomeTabReselectionEffect(scope) {
        if (lazyListState.firstVisibleItemIndex > SCROLL_WITHOUT_ANIMATION_FROM) {
            lazyListState.scrollToItem(SCROLL_WITHOUT_ANIMATION_FROM)
        }
        lazyListState.animateScrollToItem(0)
    }
    val filtersState = state.roomListState.filtersState
    var lastFiltersInUse by remember { mutableStateOf(filtersState) }
    val areTokensLeaving = !filtersState.hasAnyFilterSelected
    val tokensState = if (areTokensLeaving) lastFiltersInUse else filtersState
    SideEffect { lastFiltersInUse = tokensState }
    // «Connecting…» in place of «Chats» while sync isn't live, the room header's words (operator, 2026-12-12, as in Telegram)
    val title = stringResource(if (state.isConnecting) SpiralStrings.screen_room_header_connecting else R.string.screen_home_tab_chats)
    // A live region while it says «Connecting…»: each start is said, as on iOS, which also says it when the screen appears
    // connecting; «Chats» returning is not news. Android 16 deprecates announcements, so there is no other way to say it.
    HomeTabPage(
        title = title,
        scope = scope,
        modifier = modifier,
        titleModifier = Modifier.semantics(mergeDescendants = true) { if (state.isConnecting) liveRegion = LiveRegionMode.Polite },
        actions = {
            IconButton(onClick = onSearchClick) {
                Icon(
                    imageVector = CompoundIcons.Search(),
                    contentDescription = stringResource(CommonStrings.action_search),
                )
            }
            // Nothing to filter, and no place kept for it
            if (state.content !is ChatsContentState.Empty) {
                ChatsFilterMenuButton(state = filtersState, isShown = state.showsFilters)
            }
        },
        belowTitle = {
            // A box that is there with nothing in it: what is below the title is measured
            Box {
                AnimatedVisibility(
                    visible = state.showsFilters && filtersState.hasAnyFilterSelected,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    // While they leave they are the last ones that were in use
                    ChatsFilterTokens(
                        // To look at only: a second tap on the last one would choose it again
                        state = if (areTokensLeaving) tokensState.copy(eventSink = {}) else tokensState,
                        modifier = if (areTokensLeaving) Modifier.clearAndSetSemantics {} else Modifier,
                    )
                }
            }
        },
    ) { contentPadding ->
        ChatsContent(
            state = state,
            navigation = navigation,
            lazyListState = lazyListState,
            contentPadding = contentPadding,
        )
    }
}

@PreviewsDayNight
@Composable
internal fun ChatsTabPreview(@PreviewParameter(ChatsStatePreviewParam::class) state: ChatsState) = ElementPreview {
    ContentToPreview(state)
}

@Preview
@Composable
internal fun ChatsTabA11yPreview() = ElementPreview {
    ContentToPreview(aChatsState())
}

@Composable
private fun ContentToPreview(state: ChatsState) {
    val padding = lazyColumnContentPadding
    ChatsTab(
        state = state,
        scope = object : HomeTabScope {
            override val bottomBarPadding: PaddingValues = padding
            override val reselections: Flow<Unit> = emptyFlow()
            override fun open(route: HomeRoute) = Unit
        },
        navigation = ChatsNavigation(
            onRoomClick = {},
            onRoomSettingsClick = {},
            onReportRoomClick = {},
            onStartChatClick = {},
            onSetUpRecoveryClick = {},
            onConfirmRecoveryKeyClick = {},
            onLostRecoveryKeyClick = {},
        ),
        onSearchClick = {},
    )
}
