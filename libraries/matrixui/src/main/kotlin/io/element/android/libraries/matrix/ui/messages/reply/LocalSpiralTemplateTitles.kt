/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.messages.reply

import androidx.compose.runtime.staticCompositionLocalOf
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles

/** The catalogue's titles for a quoted post (I7 § 2.5), provided by the room's flow; none outside it, where a post keeps its own title. */
@Suppress("CompositionLocalAllowlist")
val LocalSpiralTemplateTitles = staticCompositionLocalOf { SpiralTemplateTitles.None }
