/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.element.android.compound.tokens.generated.SemanticColors

/**
 * What a message's bubble draws its content with (decision 300a, W3 § 6.1; iOS `OwnBubbleStyle`): an own bubble is blue with white on
 * it, and an own message that can't be shown is hollow, with grey text.
 */
enum class BubbleInk {
    /** Incoming, or a picture with no surface: the theme's own colours. */
    None,

    /** White on the own bubble's blue. */
    Solid,

    /** An own redacted, undecryptable or unsupported message: an outline, and the theme's grey for its text. */
    Hollow,
}

/** The theme's colours with each ink applied, made once per theme by the timeline rather than once per bubble. */
@Immutable
class BubbleInkColors(val solid: SemanticColors, val hollow: SemanticColors, val onChatSurface: SemanticColors)

/** The inks of the timeline that holds the bubbles; a bubble drawn alone (a preview) makes its own. */
val LocalBubbleInkColors = staticCompositionLocalOf<BubbleInkColors?> { null }

/** A critical mark on the own bubble: [tint] on a [disc], as red on the blue reads 1.2:1. */
@Immutable
data class CriticalMark(val tint: Color, val disc: Color)

/**
 * The critical mark on the own bubble (an encryption mark, a blocked media card's disc): the solid ink's white for the disc, and the solid
 * red for the mark. The icon's red is light in dark (#E57B7B, 2.82:1 on white since 2026-11-29); the solid red reads 4.52:1 on white in
 * both themes (operator, 2026-11-29: «Інший червоний на кружечку»). Drawn through [criticalMarkOnDisc].
 */
val BubbleInkColors.criticalMark: CriticalMark
    get() = solid.criticalMarkOfSolidInk()

/** [criticalMark] from the solid ink itself: only [BubbleInkColors.solid] has white for its text, so it is kept to this module. */
internal fun SemanticColors.criticalMarkOfSolidInk(): CriticalMark = CriticalMark(tint = bgCriticalPrimary, disc = textPrimary)

/** The inks for [base] and the own bubble's [fill]. */
fun bubbleInkColors(base: SemanticColors, fill: Color): BubbleInkColors = BubbleInkColors(
    solid = base.ownBubbleInk(fill),
    hollow = base.copy(textPrimary = base.textSecondary),
    // An incoming bubble on the picture is white like the canvas: what upstream paints with the canvas colour (a file's badge, the
    // play button) takes the grey it had on upstream's grey bubble
    onChatSurface = base.copy(bgCanvasDefault = base.bgSubtleSecondary),
)

/**
 * White for text, links, icons, the time and the ticks; what can be pressed is white with the blue in it; a quote, a chip and code darken
 * the blue, as white on a white tint would read under 4.5:1. Red keeps its colour; a critical mark is drawn on a white disc
 * ([criticalMark]) by whoever draws it.
 */
private fun SemanticColors.ownBubbleInk(fill: Color): SemanticColors {
    val ink = textOnSolidPrimary
    val darker = Color.Black.copy(alpha = 0.15f) // raw: iOS's quote and chip fill on the blue, 6.22:1 under white
    return copy(
        textPrimary = ink,
        textSecondary = ink,
        textLinkExternal = ink,
        textActionPrimary = ink,
        textActionAccent = ink,
        iconPrimary = ink,
        iconSecondary = ink,
        iconTertiary = ink,
        iconAccentTertiary = ink,
        iconPrimaryAlpha = ink,
        iconSecondaryAlpha = ink,
        iconTertiaryAlpha = ink,
        bgActionPrimaryRest = ink,
        textOnSolidPrimary = fill,
        iconOnSolidPrimary = fill,
        // A file's badge, the voice message's play button and its speed: discs on the canvas colour upstream
        bgCanvasDefault = darker,
        bgSubtleSecondary = darker,
        bgSubtleTertiary = darker,
        borderInteractiveSecondary = ink.copy(alpha = 0.45f),
        separatorPrimary = ink.copy(alpha = 0.45f),
        // A poll's answer is a radio button or a checkbox since Element's v26.12.3: its ring and its fill white, as its icons were
        // (a checkbox's tick is textOnSolidPrimary, the blue: Checkbox.kt)
        borderInteractivePrimary = ink,
        bgAccentRest = ink,
    )
}
