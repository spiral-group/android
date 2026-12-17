/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.MultiParagraphIntrinsics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.ceil

/**
 * A row of round actions under a hero, such as room details' Call, Video, Settings, More; [content] draws them, [titles] lists each
 * one's titles in the same order, the one it shows first and those it can change to. A row whose actions and titles differ in number
 * fails: they are two views of one list.
 *
 * Each action is as wide as its titles' longest word needs plus the same share of the rest of the row, so a long word takes room from a
 * short one instead of breaking and the titles are as far from each other everywhere. No action is narrower than 48 dp, a touch
 * target, unless the row is narrower than that for each.
 *
 * All titles are drawn at one size: Compound's medium body, or the largest smaller size at which every word fits its action. They never
 * come out smaller than 14 dp, the medium body at 100 %, when the font scale is above 100 % (operator, 2026-11-30), nor than Compound's
 * smallest body (11 sp) at 100 % or below. At that floor the words that still don't fit take room from the widest ones only, and a
 * word wider than its action breaks with a hyphen, the last resort; a title of several words wraps between them.
 */
@Composable
fun SpiralActionRow(
    titles: ImmutableList<ImmutableList<String>>,
    modifier: Modifier = Modifier,
    content: @Composable SpiralActionRowScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val fontFamilyResolver = LocalFontFamilyResolver.current
        val style = spiralActionTitleStyle()
        val smallest = ElementTheme.typography.fontBodyXsMedium.fontSize
        // Unbounded (a row in a horizontal scroll): each action as wide as it needs
        val width = constraints.maxWidth.takeIf { constraints.hasBoundedWidth }
        val row = remember(titles, width, density, fontFamilyResolver, style, smallest) {
            ActionRowMeasures(titles, width, density, fontFamilyResolver, style, smallest).resolve()
        }
        val scope = remember(row) { ActionRowScope(row.titleSize, row.hyphenated) }
        Layout(content = { scope.content() }) { measurables, constraints ->
            check(row.widths.size == measurables.size) { "SpiralActionRow: ${row.widths.size} actions' titles for ${measurables.size} actions" }
            val placeables = measurables.zip(row.widths) { measurable, actionWidth -> measurable.measure(Constraints.fixedWidth(actionWidth)) }
            val height = constraints.constrainHeight(placeables.maxOfOrNull { it.height } ?: 0)
            layout(row.widths.sum(), height) {
                var x = 0
                placeables.forEach {
                    it.placeRelative(x, 0)
                    x += it.width
                }
            }
        }
    }
}

/** What the actions of a [SpiralActionRow] are drawn with. */
@Stable
interface SpiralActionRowScope {
    /** The size of every title of the row, which the row decides from all of their words. */
    val titleSize: TextUnit

    /** Whether [title] has a word wider than its action even at the smallest size, and so breaks it with a hyphen. */
    fun hyphenates(title: String): Boolean
}

private class ActionRowScope(override val titleSize: TextUnit, private val hyphenated: Set<String>) : SpiralActionRowScope {
    override fun hyphenates(title: String) = title in hyphenated
}

/** The actions' widths, their titles' one size and the titles that break a word. */
private data class ActionRow(val widths: List<Int>, val titleSize: TextUnit, val hyphenated: Set<String>)

/** What [SpiralActionRow] decides from its titles' words, measured in their [style] at each size it tries. */
private class ActionRowMeasures(
    private val titles: List<List<String>>,
    private val width: Int?,
    private val density: Density,
    private val fontFamilyResolver: FontFamily.Resolver,
    private val style: TextStyle,
    private val smallest: TextUnit,
) {
    private val gap = with(density) { SpiralActionTitleGap.roundToPx() }
    private val icon = with(density) { 24.dp.roundToPx() }
    private val touchTarget = with(density) { 48.dp.roundToPx() }

    fun resolve(): ActionRow = with(density) {
        val largest = style.fontSize.value
        // Above 100 % a title is never drawn smaller than the medium body at 100 %; at 100 % or below, than the smallest body
        val floor = (if (fontScale > 1f) largest.dp else smallest.value.dp).toSp().value.coerceAtMost(largest)
        // The sizes tried, largest first, half a point apart, the floor last
        val sizes = generateSequence(largest) { it - STEP }.takeWhile { it > floor }.toList() + floor
        // The first size whose words all fit, found by halving: fitting only gets easier as the size goes down
        var low = 0
        var high = sizes.lastIndex
        while (low < high) {
            val middle = (low + high) / 2
            if (fits(sizes[middle].sp)) high = middle else low = middle + 1
        }
        val size = sizes[low].sp
        val needs = needsAt(size)
        val widths = width?.let { actionWidths(needs, it, minWidth = touchTarget) } ?: needs.map { maxOf(it, touchTarget) }
        val hyphenated = titles.indices.flatMap { i -> titles[i].filter { widestWord(listOf(it), size) > widths[i] - gap } }.toSet()
        ActionRow(widths, size, hyphenated)
    }

    private fun needsAt(size: TextUnit) = titles.map { maxOf(widestWord(it, size), icon) + gap }

    /** Whether every action gets what its words need at [size]. */
    private fun fits(size: TextUnit): Boolean {
        val width = width ?: return true
        val needs = needsAt(size)
        return actionWidths(needs, width, minWidth = touchTarget).zip(needs).all { (actionWidth, need) -> actionWidth >= need }
    }

    /** The widest word of [texts] at [size], in pixels, rounded up. */
    private fun widestWord(texts: List<String>, size: TextUnit): Int = texts.maxOfOrNull { text ->
        ceil(
            MultiParagraphIntrinsics(
                annotatedString = AnnotatedString(text),
                style = style.copy(fontSize = size),
                placeholders = emptyList(),
                density = density,
                fontFamilyResolver = fontFamilyResolver,
                softWrap = true,
            ).minIntrinsicWidth
        ).toInt()
    } ?: 0
}

private const val STEP = 0.5f

/**
 * The actions' widths in a row of [width]. None is narrower than [minWidth], a touch target, or than an even share when the row has
 * less. When the [needs] fit, each action gets its need and the same share of what is left, so the gaps between the titles are all
 * alike. When they don't, the widest are cut down to one width, as little as the row needs, so that the fewest words have to break.
 */
internal fun actionWidths(needs: List<Int>, width: Int, minWidth: Int): List<Int> {
    if (needs.isEmpty()) return needs
    val floor = minOf(minWidth, width / needs.size)
    val wanted = needs.map { maxOf(it, floor) }
    if (wanted.sum() <= width) {
        // Each its need, the same share of the rest, and below a touch target lifted to it with the others sharing what is left
        val atFloor = BooleanArray(needs.size)
        while (true) {
            val free = needs.indices.filterNot { atFloor[it] }
            val share = (width - floor * (needs.size - free.size) - free.sumOf { needs[it] }) / free.size.coerceAtLeast(1)
            val widths = needs.indices.map { if (atFloor[it]) floor else needs[it] + share }
            val below = free.filter { widths[it] < floor }
            if (below.isEmpty()) return withRoundingSpread(widths, width)
            below.forEach { atFloor[it] = true }
        }
    }
    // The largest cap at which the row is not wider than given
    var low = floor
    var high = wanted.max()
    while (low < high) {
        val cap = (low + high + 1) / 2
        if (wanted.sumOf { minOf(it, cap) } <= width) low = cap else high = cap - 1
    }
    return withRoundingSpread(wanted.map { minOf(it, low) }, width)
}

/** What the rounding left of [width], a pixel each from the first. */
private fun withRoundingSpread(widths: List<Int>, width: Int): List<Int> {
    val spread = widths.toMutableList()
    var rest = width - spread.sum()
    var i = 0
    while (rest > 0) {
        spread[i % spread.size]++
        rest--
        i++
    }
    return spread
}
