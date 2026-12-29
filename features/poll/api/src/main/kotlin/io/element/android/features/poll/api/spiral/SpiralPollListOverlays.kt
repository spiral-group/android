/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.api.spiral

import androidx.compose.runtime.Composable

/**
 * What the room's polls list (Room info › Polls) shows over itself of the room's sends (1.0.5): the room's resolve sheet, for a vote or an
 * end from the list that a verified user's devices or identity refused, as iOS opens it over its polls history. The list is a screen of the
 * room while it shows, as the room's own screen is.
 */
interface SpiralPollListOverlays {
    @Composable
    fun Show()
}
