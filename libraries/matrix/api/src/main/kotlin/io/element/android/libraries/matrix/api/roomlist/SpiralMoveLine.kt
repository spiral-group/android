/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.roomlist

import io.element.android.libraries.matrix.api.core.UserId

/**
 * The room list's line of a move in an interactive post (Rust's `Room.spiralLatestMoveLine`), worded for the app's language. Drawn as it
 * comes: [line] alone when there is no [sender] (an event with no sender to name), else after the mover as a message row's sender prefix,
 * in every room, DMs included, as the SDK decides (spiral.21).
 */
data class SpiralMoveLine(
    val line: String,
    val sender: SpiralMoveSender?,
)

/**
 * @property userId who moved.
 * @property displayName the name as the room knows it, decided by the SDK: disambiguated, falling back to the localpart, and isolated so
 *   a right-to-left name keeps its place. Drawn as it is.
 * @property isOwn the user's own move, drawn as the app's own word for «You».
 */
data class SpiralMoveSender(
    val userId: UserId,
    val displayName: String,
    val isOwn: Boolean,
)
