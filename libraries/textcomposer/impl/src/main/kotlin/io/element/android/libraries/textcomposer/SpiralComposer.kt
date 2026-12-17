/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.textcomposer

import androidx.compose.ui.unit.dp

/**
 * The composer bar's measures, from board 1.2 (A15 § 9.3): 8 around the bar and between its parts, a 40 dp blue "+" disc, a field 46 high
 * with a 23 corner and 16 inside, the microphone or send 44 × 48 beside it. The bottom inset is the gesture bar's, from the window.
 */
internal object SpiralComposer {
    val BAR_PADDING = 8.dp
    val ADD_DISC = 40.dp
    val ICON = 24.dp

    /** A 48 dp target around the 40 dp disc leaves 4 on each side; 4 more puts the disc 8 from the edge and 8 from the field. */
    val ADD_BUTTON_OUTER_PADDING = 4.dp

    /** A 48 dp button on the centre line of a one-line field: (8 + 46 + 8 − 48) / 2. */
    val SIDE_BUTTON_VERTICAL_PADDING = 7.dp
    val END_BUTTON_WIDTH = 44.dp
    val FIELD_MIN_HEIGHT = 46.dp
    val FIELD_CORNER = 23.dp
    val FIELD_INSET = 16.dp
}
