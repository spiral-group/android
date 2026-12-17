/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.testutils

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onRoot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The stops TalkBack makes when it is swiped through the screen from the start, each named by what it says.
 *
 * TalkBack doesn't follow the order Compose works out (its `traversalBefore`): it walks the accessibility tree, whose children
 * come in drawing order, so a Scaffold's top bar, drawn over the content, comes after it. TalkBack moves one child after the
 * next only when the child's own bounds come first and what it shows comes later; for a Scaffold, when the content starts
 * at the top of the screen, under the bar. This repeats that rule (TalkBack 16, `ReorderedChildrenIterator` and
 * `NodeCachedBoundsCalculator`), which is what the emulator's walks of 2026-12-04 showed: Element's preference pages
 * read the bar first, Spiral's pages, whose content starts under the bar, read it last.
 *
 * What it doesn't know, so a green here can still be wrong on a phone:
 * - That TalkBack ignores Compose's `traversalBefore` rests on the emulator's walks, not on TalkBack's code: a TalkBack that honours
 *   it would read Compose's own order.
 * - It measures [SemanticsNode.boundsInRoot]; TalkBack gets the bounds Compose reports, cut to what is not covered by what is
 *   drawn over the node. Where those differ, so can the order: a top bar that is one full-width stop (merged or clickable as a
 *   whole) over content that scrolls under it is such a case, and this may then say green where TalkBack reads it otherwise.
 * - It doesn't scroll, doesn't follow TalkBack's own rules of what is speakable, and knows nothing of views or windows.
 */
fun SemanticsNodeInteractionsProvider.talkBackStops(): List<String> {
    val stops = mutableListOf<String>()
    fun walk(node: SemanticsNode, insideMerging: Boolean) {
        if (!node.isShown()) return
        if (node.isStop(insideMerging)) stops += node.spoken()
        val merging = insideMerging || node.config.isMergingSemanticsOfDescendants
        TalkBackBounds().reordered(node.children.filter { it.isShown() }, merging).forEach { walk(it, merging) }
    }
    walk(onRoot(useUnmergedTree = true).fetchSemanticsNode(), insideMerging = false)
    return stops
}

private fun SemanticsNode.isShown() =
    !config.contains(SemanticsProperties.HideFromAccessibility) && boundsInRoot.width > 0f && boundsInRoot.height > 0f

/** What Compose marks as focusable for a screen reader: a node that merges its descendants, or a leaf outside one that says something. */
private fun SemanticsNode.isStop(insideMerging: Boolean): Boolean =
    config.isMergingSemanticsOfDescendants || !insideMerging && children.none { it.isShown() } && config.isSpeaking()

private fun SemanticsConfiguration.isSpeaking() =
    contains(SemanticsProperties.ContentDescription) || contains(SemanticsProperties.Text) || contains(SemanticsProperties.EditableText) ||
        contains(SemanticsProperties.StateDescription) || contains(SemanticsProperties.ToggleableState)

private fun SemanticsNode.spoken(): String {
    val words = mutableListOf<String>()
    fun collect(node: SemanticsNode) {
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { words += it }
        node.config.getOrNull(SemanticsProperties.Text)?.let { texts -> words += texts.map { it.text } }
        node.config.getOrNull(SemanticsProperties.EditableText)?.let { words += it.text }
        node.children.filter { it.isShown() }.forEach(::collect)
    }
    collect(this)
    return words.filter { it.isNotBlank() }.joinToString(" / ")
}

private data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

private fun Rect.box() = Box(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())

/** TalkBack's bounds of a node: its own when it is a stop, else what its children show, inside its own. */
private class TalkBackBounds {
    private val cache = HashMap<Int, Box>()

    fun of(node: SemanticsNode, insideMerging: Boolean): Box = cache.getOrPut(node.id) {
        val own = node.boundsInRoot.box()
        if (node.isStop(insideMerging)) return@getOrPut own
        val merging = insideMerging || node.config.isMergingSemanticsOfDescendants
        val shown = node.children.filter { it.isShown() }.map { of(it, merging) }
        if (shown.isEmpty()) return@getOrPut own
        Box(
            left = max(shown.minOf { it.left }, own.left),
            top = max(shown.minOf { it.top }, own.top),
            right = min(shown.maxOf { it.right }, own.right),
            bottom = min(shown.maxOf { it.bottom }, own.bottom),
        )
    }

    fun reordered(children: List<SemanticsNode>, insideMerging: Boolean): List<SemanticsNode> {
        val nodes = children.toMutableList()
        for (index in nodes.size - 2 downTo 0) {
            val node = nodes[index]
            val own = node.boundsInRoot.box()
            val bounds = of(node, insideMerging)
            if (bounds == own) continue
            var next = index + 1
            while (next < nodes.size &&
                compare(bounds, of(nodes[next], insideMerging)) > 0 &&
                compare(own, nodes[next].boundsInRoot.box()) < 0
            ) {
                nodes[next - 1] = nodes[next]
                nodes[next] = node
                next++
            }
        }
        return nodes
    }

    /** Before (< 0) or after (> 0): above or below when they don't share a line, else by start, top, the taller and the wider first. */
    private fun compare(a: Box, b: Box): Int = when {
        a.bottom <= b.top -> -1
        a.top >= b.bottom -> 1
        a.left != b.left -> a.left - b.left
        a.top != b.top -> a.top - b.top
        a.height != b.height -> b.height - a.height
        a.width != b.width -> b.width - a.width
        else -> -1
    }
}
