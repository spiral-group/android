/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.chats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import io.element.android.features.agents.impl.common.AgentsSyncLine
import io.element.android.features.agents.impl.detail.AgentChats
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings

/** The same rows as the agent page's chats, without their header. */
@Composable
fun AgentChatListView(
    state: AgentChatListState,
    onChatClick: (RoomId) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_agent_detail_chats_section),
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            AgentsSyncLine(line = state.line)
            AgentChats(
                chats = state.chats,
                emptyText = SpiralStrings.screen_agent_chats_empty,
                onChatClick = onChatClick,
                onRetry = { state.eventSink(AgentChatListEvent.Retry) },
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun AgentChatListViewPreview(@PreviewParameter(AgentChatListStatePreviewParam::class) state: AgentChatListState) = ElementPreview {
    AgentChatListView(state = state, onChatClick = {}, onBackClick = {})
}
