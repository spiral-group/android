/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable

/**
 * What `features/roomtools` draws in the room (W6 § 6): it is another module, so its visibility can't be part of MessagesState. Never in a
 * thread: the top column isn't drawn there.
 */
@Immutable
data class SpiralRoomToolsSlots(
    val isBannerVisible: Boolean,
    val banner: @Composable () -> Unit,
    val chip: @Composable () -> Unit,
    /** The composer's «+» row that opens the chat's tools. */
    val attachmentRow: @Composable (dismiss: () -> Unit) -> Unit,
) {
    companion object {
        val None = SpiralRoomToolsSlots(isBannerVisible = false, banner = {}, chip = {}, attachmentRow = {})
    }
}
