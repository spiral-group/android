/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.roomlist

/**
 * The timeline's own row for a room's latest event, where the SDK draws one: today an agent's `com.spiral.tools` change (Rust's
 * `Room.spiralLatestToolsRow()`). The room list words it as the timeline does, complete and naming its actor, so with no sender prefix.
 */
interface SpiralLatestEventRow
