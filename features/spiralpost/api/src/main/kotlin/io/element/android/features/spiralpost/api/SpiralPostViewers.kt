/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import kotlinx.coroutines.flow.StateFlow

/**
 * Whether a post of this room is open full screen in any of its timelines (room, thread, pinned; W9 § 4.8), for what the room's flow draws
 * above its screens: nothing of it may show over the viewer, nor reach a screen reader behind it.
 */
interface SpiralPostViewers {
    val isOpen: StateFlow<Boolean>
}
