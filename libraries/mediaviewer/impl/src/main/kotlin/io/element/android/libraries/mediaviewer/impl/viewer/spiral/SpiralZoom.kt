/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.runtime.staticCompositionLocalOf
import me.saket.telephoto.zoomable.DoubleClickToZoomListener

/** The viewer's double tap goes to 2.5×, as on iOS (W10 § 6.1); a pinch still goes to the page's own maximum (4×). */
const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * What a double tap on a picture or a video does. Upstream's default everywhere; Spiral's viewer provides [DOUBLE_TAP_ZOOM],
 * so that [io.element.android.libraries.mediaviewer.impl.local.LocalMediaView]'s signature doesn't change.
 */
val LocalDoubleClickToZoom = staticCompositionLocalOf { DoubleClickToZoomListener.cycle() }
