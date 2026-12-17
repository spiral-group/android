/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.theme

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Expect
import io.element.android.compound.theme.bubbleInkColors
import io.element.android.compound.theme.criticalMark
import io.element.android.compound.theme.onInverseFill
import io.element.android.compound.theme.toMaterialColorScheme
import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.compound.tokens.spiral.generated.SpiralColors
import io.element.android.compound.tokens.spiral.generated.spiralColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralColorsLight
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsLight
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The contrast layer of A9 § 3.6: the colours the app draws text and icons with, each on every ground it can sit on, from the theme's
 * own objects (Spiral's palette, light and dark), at WCAG's floors: 4.5:1 for text, 3:1 for large text, icons and a control's edge.
 * A pair under its floor is a finding for the operator, kept in [KNOWN_FINDINGS] with its ratio pinned; the tokens are the brand's, so
 * the fix is never made here. Here and not in `:libraries:compound`, because the incoming bubble's ground without the picture
 * ([messageFromOtherBackground]) is an alias of this module.
 *
 * High contrast (A7) has no Spiral tokens and isn't selected, so it has no pairs here yet.
 */
class SpiralContrastTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the formula gives WCAG's ratios, a translucent colour composited first`() {
        // A9 § 3.6's golden values, computed: black on white, the two greys either side of 4.5, half black (#7F7F7F), white on white
        for ((fg, bg, ratio) in listOf(
            Triple(0xFF000000, 0xFFFFFFFF, 21.0),
            Triple(0xFF777777, 0xFFFFFFFF, 4.48),
            Triple(0xFF767676, 0xFFFFFFFF, 4.54),
            Triple(0x80000000, 0xFFFFFFFF, 4.0),
            Triple(0xFFFFFFFF, 0xFFFFFFFF, 1.0),
        )) {
            val name = String.format(Locale.ROOT, "#%08X on #%08X", fg, bg)
            expect.withMessage(name).that(contrast(Color(fg), Color(bg))).isWithin(0.01).of(ratio)
        }
    }

    @Test
    fun `every text reads 4,5 to 1 and every icon and control edge 3 to 1 on what it is drawn on, but the operator's known findings`() {
        val ratios = themes.flatMap { (theme, colors, spiral) -> pairs(colors, spiral).map { "$theme ${it.name}" to it } }
            .associate { (name, pair) -> name to (contrast(pair.fg, pair.bg) to pair.floor) }
        val failing = ratios.filterValues { (ratio, floor) -> ratio < floor }
        val unexpected = failing.filterKeys { it !in KNOWN_FINDINGS }
            .map { (name, it) -> String.format(Locale.ROOT, "%s: %.2f:1, under %.1f:1", name, it.first, it.second) }
        expect.withMessage("pairs under their floor").that(unexpected).isEmpty()
        // A known finding that reads well now (the brand changed the colour) leaves the list
        expect.withMessage("known findings that no longer fail, or name no pair").that(KNOWN_FINDINGS.keys - failing.keys).isEmpty()
        // Each is pinned to its ratio, so a token that makes it worse turns this red as surely as a new finding
        for ((name, known) in KNOWN_FINDINGS) {
            val ratio = ratios[name]?.first ?: continue
            expect.withMessage("the ratio of the known finding $name").that(ratio).isWithin(0.01).of(known.ratio)
        }
    }

    @Test
    fun `the inverse fills' colour changes nothing in light, where the canvas is the on-solid white`() {
        val c = spiralCompoundColorsLight
        expect.withMessage("onInverseFill").that(c.onInverseFill).isEqualTo(c.textOnSolidPrimary)
        expect.withMessage("onInverseFill against the icon's").that(c.onInverseFill).isEqualTo(c.iconOnSolidPrimary)
        val m = c.toMaterialColorScheme()
        for ((name, colour) in listOf(
            "inversePrimary" to m.inversePrimary,
            "onSecondary" to m.onSecondary,
            "onTertiary" to m.onTertiary,
            "inverseOnSurface" to m.inverseOnSurface,
            "onError" to m.onError,
        )) {
            expect.withMessage(name).that(colour).isEqualTo(c.textOnSolidPrimary)
        }
    }

    private data class ContrastPair(val name: String, val fg: Color, val bg: Color, val floor: Double)

    private data class KnownFinding(val ratio: Double, val where: String)

    private val themes = listOf(
        Triple("light", spiralCompoundColorsLight, spiralColorsLight),
        Triple("dark", spiralCompoundColorsDark, spiralColorsDark),
    )

    /**
     * A9 § 3.6's list on every ground text can sit on: the canvas, the subtle grey, the incoming bubble on the picture and without it
     * (Increase Contrast, a card, the assistant's welcome); the text on a primary button; the own bubble's ink and its darker chip;
     * the white that Spiral's own fills carry; icons and edges.
     */
    private fun pairs(c: SemanticColors, s: SpiralColors): List<ContrastPair> = buildList {
        val texts = listOf(
            "textPrimary" to c.textPrimary,
            "textSecondary" to c.textSecondary,
            "textLinkExternal" to c.textLinkExternal,
            "textCriticalPrimary" to c.textCriticalPrimary,
            "textSuccessPrimary" to c.textSuccessPrimary,
        )
        val bubbles = listOf(
            "the incoming bubble on the picture (chatBackgroundSurface)" to s.chatBackgroundSurface,
            "the incoming bubble without the picture (messageFromOtherBackground)" to c.messageFromOtherBackground,
        )
        val grounds = listOf("bgCanvasDefault" to c.bgCanvasDefault, "bgSubtleSecondary" to c.bgSubtleSecondary) + bubbles
        for ((ground, bg) in grounds) {
            for ((text, fg) in texts) add(ContrastPair("$text on $ground", fg, bg.over(c.bgCanvasDefault), TEXT))
        }
        // A person's name in a group, over their message
        val senders = listOf(
            "senderCoral" to s.senderCoral,
            "senderAmber" to s.senderAmber,
            "senderGreen" to s.senderGreen,
            "senderTeal" to s.senderTeal,
            "senderAzure" to s.senderAzure,
            "senderViolet" to s.senderViolet,
            "senderMagenta" to s.senderMagenta,
        )
        for ((ground, bg) in bubbles) {
            for ((sender, fg) in senders) add(ContrastPair("$sender on $ground", fg, bg.over(c.bgCanvasDefault), TEXT))
        }
        add(ContrastPair("textOnSolidPrimary on bgActionPrimaryRest", c.textOnSolidPrimary, c.bgActionPrimaryRest.over(c.bgCanvasDefault), TEXT))
        // The own bubble is drawn with its ink (BubbleInk.Solid): white text, links and secondary lines on the blue, and on its darker
        // block (a quote, a chip, code)
        val ink = bubbleInkColors(c, s.ownBubble).solid
        for ((text, fg) in listOf("textPrimary" to ink.textPrimary, "textSecondary" to ink.textSecondary, "textLinkExternal" to ink.textLinkExternal)) {
            add(ContrastPair("$text on the own bubble (ownBubble, its ink)", fg, s.ownBubble, TEXT))
        }
        add(ContrastPair("textPrimary on the own bubble's darker chip (its ink)", ink.textPrimary, ink.bgCanvasDefault.over(s.ownBubble), TEXT))
        // Spiral's fills under white: a green fill's text, the placeholder avatar's initial (small text at 16–32 pt, large from 52 pt)
        add(ContrastPair("white on successFill", Color.White, s.successFill, TEXT))
        add(ContrastPair("white on avatarMonogramSmallTop", Color.White, s.avatarMonogramSmallTop, TEXT))
        add(ContrastPair("white on avatarMonogramSmallBottom", Color.White, s.avatarMonogramSmallBottom, TEXT))
        add(ContrastPair("white on avatarMonogramTop (large text)", Color.White, s.avatarMonogramTop, LARGE_TEXT))
        add(ContrastPair("white on avatarMonogramBottom (large text)", Color.White, s.avatarMonogramBottom, LARGE_TEXT))
        for ((name, fg) in listOf(
            "iconPrimary" to c.iconPrimary,
            "iconSecondary" to c.iconSecondary,
            "borderInteractivePrimary" to c.borderInteractivePrimary,
        )) {
            add(ContrastPair("$name on bgCanvasDefault", fg, c.bgCanvasDefault, NON_TEXT))
        }
        // The status icons the brand moved on 2026-11-29, on the canvas and the subtle grey
        for ((name, fg) in listOf("iconCriticalPrimary" to c.iconCriticalPrimary, "iconSuccessPrimary" to c.iconSuccessPrimary)) {
            add(ContrastPair("$name on bgCanvasDefault", fg, c.bgCanvasDefault, NON_TEXT))
            add(ContrastPair("$name on bgSubtleSecondary", fg, c.bgSubtleSecondary.over(c.bgCanvasDefault), NON_TEXT))
        }
        // A white glyph on the solid red: the feed's like badge, a blocked media card's disc
        add(ContrastPair("iconOnSolidPrimary on bgCriticalPrimary (the like badge)", c.iconOnSolidPrimary, c.bgCriticalPrimary, NON_TEXT))
        // Element's foreground-coloured fills, under the colour Spiral draws on them: the media viewer's play button and audio disc,
        // the composer's close button, the search fields' clear button, another person's mention pill, the account picker's badge
        for ((fill, bg) in listOf(
            "iconPrimary" to c.iconPrimary,
            "iconSecondary" to c.iconSecondary,
            "bgBadgePrimary" to c.bgBadgePrimary,
        )) {
            add(ContrastPair("onInverseFill on $fill", c.onInverseFill, bg, NON_TEXT))
        }
        add(ContrastPair("onInverseFill on bgBadgePrimary (a mention pill's name)", c.onInverseFill, c.bgBadgePrimary, TEXT))
        // Material's inverse pairs: the snackbar's text and action, and the on-colours of its error, secondary and tertiary
        val material = c.toMaterialColorScheme()
        add(ContrastPair("inverseOnSurface on inverseSurface (the snackbar)", material.inverseOnSurface, material.inverseSurface, TEXT))
        add(ContrastPair("inversePrimary on inverseSurface (the snackbar's action, Snackbar.kt)", material.inversePrimary, material.inverseSurface, TEXT))
        add(ContrastPair("onError on error", material.onError, material.error, NON_TEXT))
        add(ContrastPair("onSecondary on secondary", material.onSecondary, material.secondary, NON_TEXT))
        add(ContrastPair("onTertiary on tertiary", material.onTertiary, material.tertiary, NON_TEXT))
        // The counter badge's white count on its solid fills (CounterAtom)
        add(ContrastPair("textOnSolidPrimary on bgCriticalPrimary (the counter)", c.textOnSolidPrimary, c.bgCriticalPrimary, TEXT))
        add(ContrastPair("textOnSolidPrimary on bgAccentRest (the counter)", c.textOnSolidPrimary, c.bgAccentRest, TEXT))
        // The critical mark on the own bubble, on its white disc: the encryption mark, a blocked media card
        val mark = bubbleInkColors(c, s.ownBubble).criticalMark
        add(ContrastPair("the critical mark on its white disc (the own bubble)", mark.tint, mark.disc, NON_TEXT))
    }

    private companion object {
        const val TEXT = 4.5
        const val LARGE_TEXT = 3.0
        const val NON_TEXT = 3.0

        /**
         * Pairs under their floor, reported to the operator, who decides the brand's tokens (never changed here; the operator's word,
         * 2026-11-29): the pair's whole name, its ratio when found (pinned within 0.01) and where it shows. Empty since the brand raised
         * light textSuccessPrimary to #2A7D53 and dark textCriticalPrimary to #E57B7B (DECISIONS 2026-11-29, «Змінити два токени»): the
         * four pairs they failed on now read 4.5:1, so the old values coming back turns the test above red as new findings.
         */
        val KNOWN_FINDINGS = emptyMap<String, KnownFinding>()
    }
}

/** WCAG 2's contrast ratio, (L1 + 0.05) / (L2 + 0.05), of [fg] composited over an opaque [bg]. */
internal fun contrast(fg: Color, bg: Color): Double {
    val a = luminance(fg.over(bg))
    val b = luminance(bg)
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)
}

/** [this] composited over [ground] in sRGB, as the screen draws it; an opaque colour stays as it is. */
private fun Color.over(ground: Color): Color {
    val a = alpha
    if (a >= 1f) return this
    fun channel(top: Float, bottom: Float) = top * a + bottom * (1 - a)
    return Color(channel(red, ground.red), channel(green, ground.green), channel(blue, ground.blue))
}

/** WCAG 2's relative luminance of an opaque sRGB colour. */
private fun luminance(color: Color): Double {
    fun linear(c: Float): Double = if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
}
