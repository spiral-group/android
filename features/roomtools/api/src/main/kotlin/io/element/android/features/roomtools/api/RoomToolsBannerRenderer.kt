/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import io.element.android.libraries.agents.api.tools.ToolsBannerItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** The tools that are on in a room, over its timeline (W6 § 6). One per room, while it is open. */
interface RoomToolsBannerRenderer {
    @Composable
    fun present(): RoomToolsBannerState

    /** The banner itself, when no message is pinned. Draws nothing without tools. */
    @Composable
    fun Banner(state: RoomToolsBannerState, onManage: () -> Unit, modifier: Modifier)

    /** The chip in the pinned messages' banner. Draws nothing without tools. */
    @Composable
    fun Chip(state: RoomToolsBannerState, onManage: () -> Unit, modifier: Modifier)
}

@Immutable
data class RoomToolsBannerState(
    /** Every tool that is on, the agent changed last first. */
    val items: ImmutableList<ToolsBannerItem>,
    /** The one the banner says; it stays while it is there. */
    val selectedId: String?,
    val eventSink: (RoomToolsBannerEvent) -> Unit,
) {
    val isVisible: Boolean get() = items.isNotEmpty()
    val selected: ToolsBannerItem? get() = items.find { it.id == selectedId }

    companion object {
        val Hidden = RoomToolsBannerState(persistentListOf(), null) {}
    }
}

sealed interface RoomToolsBannerEvent {
    /** The text was tapped: the next tool. */
    data object Rotate : RoomToolsBannerEvent
}
