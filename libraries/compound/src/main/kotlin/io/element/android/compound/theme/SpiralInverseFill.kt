/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.ui.graphics.Color
import io.element.android.compound.tokens.generated.SemanticColors

/**
 * The colour of a glyph or text on an inverse fill: a fill drawn in a foreground colour (iconPrimary, iconSecondary, bgBadgePrimary,
 * Material's inverse surface). Element's on-solid colours equal the canvas in both themes, so its code pairs them with these fills.
 * Spiral's on-solid colours are white in both themes, for the white on the brand's orange, and on these fills in dark they come out
 * white on white or close to it: the media viewer's play button, another person's mention pill, the snackbar. The canvas colour is
 * what Element draws there; in light it is the same white, so only dark changes.
 *
 * It reads the token, not the composition's canvas: inside the own bubble (BubbleInk) or over a transparent ProvideCanvasColor the
 * canvas is overridden, and an inverse fill drawn there needs its own colour.
 */
val SemanticColors.onInverseFill: Color
    get() = bgCanvasDefault
