/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/**
 * Room details' row of actions in the widths and font sizes a phone has: no title breaks inside a word, the titles are as far from each
 * other everywhere, and every action stays a touch target.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralActionRowTest : RobolectricTest() {
    private class Action(val title: String, val others: List<String> = emptyList())

    private companion object {
        const val ROW = "row"
    }

    private val english = listOf(Action("Call"), Action("Video"), Action("Settings"), Action("More"))
    private val ukrainian = listOf(Action("Дзвінок"), Action("Відео"), Action("Налаштування"), Action("Ще"))

    // As room details draw them: the own agent's Settings keeps Mute's and Unmute's room, a group's Mute keeps Unmute's
    private val ukrainianOwnAgent = listOf(
        Action("Дзвінок"),
        Action("Відео"),
        Action("Налаштування", listOf("Вимкнути звук", "Увімкнути звук")),
        Action("Ще"),
    )
    private val ukrainianGroup = listOf(
        Action("Дзвінок"),
        Action("Відео"),
        Action("Вимкнути звук", listOf("Увімкнути звук")),
        Action("Запросити"),
        Action("Ще"),
    )
    private val englishGroup = listOf(
        Action("Call"),
        Action("Video"),
        Action("Mute", listOf("Settings", "Unmute")),
        Action("Invite"),
        Action("More"),
    )

    // A 360 dp phone, less the row's 4 dp on each side; 320 dp less the same
    @Test
    fun `Ukrainian titles keep their words whole on a phone`() = assertRow(ukrainian, rowWidth = 352, fontScale = 1f)

    @Test
    fun `Ukrainian titles keep their words whole at 320 dp`() = assertRow(ukrainian, rowWidth = 312, fontScale = 1f)

    @Test
    fun `English titles keep their words whole at 200 percent`() = assertRow(english, rowWidth = 352, fontScale = 2f)

    @Test
    fun `English titles keep their words whole at 200 percent and 320 dp`() = assertRow(english, rowWidth = 312, fontScale = 2f)

    @Test
    fun `the own agent's Ukrainian actions keep their words whole at 200 percent`() = assertRow(ukrainianOwnAgent, rowWidth = 352, fontScale = 2f)

    @Test
    fun `the own agent's Ukrainian actions keep their words whole at 200 percent and 320 dp`() =
        assertRow(ukrainianOwnAgent, rowWidth = 312, fontScale = 2f)

    // At 14 dp the group's words need more than the row: the widest break with a hyphen, the rest stay whole
    @Test
    fun `a Ukrainian group's actions at 200 percent break only their widest words, with a hyphen`() =
        assertFloorAbove100(ukrainianGroup, rowWidth = 352, whole = listOf("Дзвінок", "Відео", "Ще"))

    // The operator, 2026-11-30: above 100 % titles shrink together, never below 14 dp; what still doesn't fit wraps, a word with a hyphen
    @Test
    fun `above 100 percent no title is smaller than 14 dp, and a two-word title wraps between its words`() {
        assertFloorAbove100(ukrainianGroup, rowWidth = 312, whole = listOf("Дзвінок", "Відео", "Ще"))
        assertFloorAbove100(englishGroup, rowWidth = 352)
        assertFloorAbove100(englishGroup, rowWidth = 312)
    }

    @Test
    fun `at 100 percent titles still shrink below 14 sp, never below 11 sp`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(ukrainianGroup, rowWidth = 200, fontScale = 1f)
        val sizes = ukrainianGroup.map { layoutOf(it.title).layoutInput.style.fontSize.value }
        assertWithMessage("the sizes $sizes").that(sizes.max()).isLessThan(14f)
        assertWithMessage("the sizes $sizes").that(sizes.min()).isAtLeast(11f)
    }

    @Test
    fun `a Ukrainian group's row at 200 percent on 320 dp keeps its height and places as Mute becomes Unmute`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val mute = mutableStateOf("Вимкнути звук")
            setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                    ElementTheme {
                        val others = listOf("Вимкнути звук", "Увімкнути звук").filter { it != mute.value }
                        val group = listOf(Action("Дзвінок"), Action("Відео"), Action(mute.value, others), Action("Запросити"), Action("Ще"))
                        SpiralActionRow(titles = titlesOf(group), modifier = Modifier.width(312.dp).testTag(ROW)) {
                            group.forEach { ActionOf(it) }
                        }
                    }
                }
            }
            waitForIdle()
            val names = listOf("Дзвінок", "Відео", "Запросити", "Ще")
            fun places() = names.associateWith { onNodeWithText(it).fetchSemanticsNode().boundsInRoot } +
                mapOf(ROW to onNodeWithTag(ROW).fetchSemanticsNode().boundsInRoot)
            val before = places()
            mute.value = "Увімкнути звук"
            waitForIdle()
            assertThat(places()).isEqualTo(before)
        }

    @Test
    fun `in a right-to-left row the first action is at the right`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(ukrainian, rowWidth = 352, fontScale = 1f, layoutDirection = LayoutDirection.Rtl)
        val lefts = ukrainian.map { onNodeWithText(it.title).fetchSemanticsNode().boundsInRoot.left }
        assertWithMessage("the titles' left edges $lefts").that(lefts).isInStrictOrder(Comparator.reverseOrder<Float>())
    }

    @Test
    fun `titles are as far from each other everywhere, at least 12 dp`() {
        assertEqualGaps(english, rowWidth = 352, fontScale = 1f)
        assertEqualGaps(ukrainian, rowWidth = 352, fontScale = 1f)
        assertEqualGaps(english, rowWidth = 352, fontScale = 2f)
        // A title of two words on one line
        assertEqualGaps(listOf(Action("Call"), Action("Mute all"), Action("More")), rowWidth = 352, fontScale = 1f)
    }

    // A group's five actions at 200 % on 320 dp: the words don't fit, Mute keeps Unmute's room, a short title's action is raised to 48 dp
    @Test
    fun `when the words don't fit, every title steps down alike, one that may change too`() {
        assertTitlesAlike(englishGroup)
        assertTitlesAlike(ukrainianGroup)
    }

    private fun assertTitlesAlike(actions: List<Action>) = runAndroidComposeUiTest<ComponentActivity> {
        setRow(actions, rowWidth = 312, fontScale = 2f)
        val sizes = actions.associate { action -> action.title to layoutOf(action.title).layoutInput.style.fontSize.value }
        assertWithMessage("the titles' sizes $sizes").that(sizes.values.max() - sizes.values.min()).isAtMost(1f)
        assertWithMessage("the titles' sizes $sizes").that(sizes.values.max()).isLessThan(13.5f)
    }

    @Test
    fun `a title at its smallest keeps the row still when a neighbour changes`() = runAndroidComposeUiTest<ComponentActivity> {
        // So narrow that the titles reach their smallest size
        val mute = mutableStateOf("Вимкнути звук")
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                ElementTheme {
                    val others = listOf("Вимкнути звук", "Увімкнути звук").filter { it != mute.value }
                    val titles = listOf(listOf("Дзвінок"), listOf(mute.value) + others, listOf("Запросити"), listOf("Ще"))
                    SpiralActionRow(titles = titles.map { it.toImmutableList() }.toImmutableList(), modifier = Modifier.width(200.dp)) {
                        SpiralActionButton(title = "Дзвінок", imageVector = CompoundIcons.Settings(), onClick = {})
                        SpiralActionButton(
                            title = mute.value,
                            imageVector = CompoundIcons.Settings(),
                            onClick = {},
                            otherTitles = others.toImmutableList(),
                        )
                        SpiralActionButton(title = "Запросити", imageVector = CompoundIcons.Settings(), onClick = {})
                        SpiralActionButton(title = "Ще", imageVector = CompoundIcons.Settings(), onClick = {})
                    }
                }
            }
        }
        waitForIdle()
        val before = listOf("Дзвінок", "Запросити", "Ще").associateWith { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        mute.value = "Увімкнути звук"
        waitForIdle()
        val after = listOf("Дзвінок", "Запросити", "Ще").associateWith { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        assertThat(after).isEqualTo(before)
    }

    @Test
    fun `the slack is shared evenly, so every gap is the same`() {
        // The 82 left over is shared, 20 each and a pixel each of the rounding to the first: «Ще»'s 40 + 20 is a touch target already
        assertThat(actionWidths(listOf(50, 60, 120, 40), width = 352, minWidth = 48)).containsExactly(71, 81, 140, 60).inOrder()
        // Only an action still below 48 after its share is raised to it; the others share what is left
        assertThat(actionWidths(listOf(20, 100, 100), width = 230, minWidth = 48)).containsExactly(48, 91, 91).inOrder()
        // Needs exactly as wide as the row; no needs at all; one action
        assertThat(actionWidths(listOf(100, 100, 152), width = 352, minWidth = 48)).containsExactly(100, 100, 152).inOrder()
        assertThat(actionWidths(listOf(0, 0, 0), width = 300, minWidth = 48)).containsExactly(100, 100, 100).inOrder()
        assertThat(actionWidths(listOf(50), width = 300, minWidth = 48)).containsExactly(300)
        // A row narrower than four touch targets: an even share is the floor
        assertThat(actionWidths(listOf(10, 10, 10, 10), width = 160, minWidth = 48)).containsExactly(40, 40, 40, 40).inOrder()
        assertThat(actionWidths(listOf(100, 100, 152), width = 352, minWidth = 48)).containsExactly(100, 100, 152).inOrder()
        assertThat(actionWidths(emptyList(), width = 352, minWidth = 48)).isEmpty()
    }

    @Test
    fun `words wider than the row take room from the widest only, every action a touch target`() {
        assertThat(actionWidths(listOf(100, 100, 200), width = 300, minWidth = 48)).containsExactly(100, 100, 100).inOrder()
        // «Ще» keeps a touch target, the two widest are cut to one width
        assertThat(actionWidths(listOf(30, 200, 200), width = 300, minWidth = 48)).containsExactly(48, 126, 126).inOrder()
        assertThat(actionWidths(listOf(52, 112, 72), width = 200, minWidth = 48)).containsExactly(52, 76, 72).inOrder()
        // Narrower than four touch targets
        assertThat(actionWidths(listOf(100, 100, 100, 100), width = 160, minWidth = 48)).containsExactly(40, 40, 40, 40).inOrder()
    }

    /**
     * No title under 14 dp at 200 %; a title breaks inside a word only where the row chose a hyphen for it, and the [whole] titles not at
     * all; a title of several words wraps between them first; every action a touch target.
     */
    private fun assertFloorAbove100(actions: List<Action>, rowWidth: Int, whole: List<String> = emptyList()) = runAndroidComposeUiTest<ComponentActivity> {
        setRow(actions, rowWidth, fontScale = 2f)
        actions.forEach { action ->
            val title = action.title
            val layout = layoutOf(title)
            assertWithMessage("\"$title\"'s size at 200 %").that(layout.layoutInput.style.fontSize.value * 2f).isAtLeast(14f - 0.01f)
            val breaks = (0 until layout.lineCount - 1).map { layout.getLineEnd(it, visibleEnd = true) }
            val insideWords = breaks.filterNot { title.getOrNull(it)?.isWhitespace() == true }
            val hyphenates = layout.layoutInput.style.hyphens == Hyphens.Auto
            assertWithMessage("\"$title\" breaks inside a word at $insideWords without a hyphen").that(insideWords.isEmpty() || hyphenates).isTrue()
            if (title in whole) assertWithMessage("\"$title\" breaks at $insideWords").that(insideWords).isEmpty()
            // Between its words first: a two-word title's last word starts a line
            if (' ' in title && layout.lineCount > 1) {
                assertWithMessage("\"$title\" wraps between its words").that(breaks).contains(title.lastIndexOf(' '))
            }
        }
        val dp = activity!!.resources.displayMetrics.density
        val widths = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot.width }
        assertWithMessage("the actions' widths $widths").that(widths.min()).isAtLeast(minOf(48 * dp, rowWidth * dp / actions.size) - 1)
    }

    /** Whole words, each title its own text, and every action at least 48 dp wide, or an even share when the row has less. */
    private fun assertRow(actions: List<Action>, rowWidth: Int, fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        setRow(actions, rowWidth, fontScale)
        actions.forEach { action ->
            val title = action.title
            val layout = layoutOf(title)
            assertThat(layout.multiParagraph.intrinsics.annotatedString.text).isEqualTo(title)
            val breaks = (0 until layout.lineCount - 1).map { layout.getLineEnd(it, visibleEnd = true) }
            assertWithMessage("\"$title\" breaks inside a word at $breaks").that(breaks.all { title.getOrNull(it)?.isWhitespace() == true }).isTrue()
            // What the accessibility check reads as cut sideways
            assertWithMessage(
                "\"$title\" overflows its width: size ${layout.size}, paragraph ${layout.multiParagraph.width}, ${layout.layoutInput.constraints}"
            ).that(layout.hasVisualOverflow).isFalse()
        }
        val dp = activity!!.resources.displayMetrics.density
        val target = minOf(48 * dp, rowWidth * dp / actions.size) - 1
        val widths = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot.width }
        assertThat(widths).hasSize(actions.size)
        assertWithMessage("the actions' widths $widths").that(widths.min()).isAtLeast(target)
    }

    /** The gaps between neighbouring titles' ink are all alike, to a pixel or two, and at least 12 dp. */
    private fun assertEqualGaps(actions: List<Action>, rowWidth: Int, fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        setRow(actions, rowWidth, fontScale)
        val ink = actions.map { action ->
            val left = onNodeWithText(action.title).fetchSemanticsNode().boundsInRoot.left
            val layout = layoutOf(action.title)
            assertThat(layout.lineCount).isEqualTo(1)
            Pair(left + layout.getLineLeft(0), left + layout.getLineRight(0))
        }
        val gaps = ink.zipWithNext { a, b -> b.first - a.second }
        val dp = activity!!.resources.displayMetrics.density
        assertWithMessage("the gaps $gaps").that(gaps.max() - gaps.min()).isAtMost(2f)
        assertWithMessage("the gaps $gaps").that(gaps.min()).isAtLeast(12 * dp - 1)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(
        actions: List<Action>,
        rowWidth: Int,
        fontScale: Float,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalLayoutDirection provides layoutDirection,
            ) {
                ElementTheme {
                    SpiralActionRow(titles = titlesOf(actions), modifier = Modifier.width(rowWidth.dp)) {
                        actions.forEach { ActionOf(it) }
                    }
                }
            }
        }
    }

    private fun titlesOf(actions: List<Action>) = actions.map { (listOf(it.title) + it.others).toImmutableList() }.toImmutableList()

    @Composable
    private fun SpiralActionRowScope.ActionOf(action: Action) {
        SpiralActionButton(
            title = action.title,
            imageVector = CompoundIcons.Settings(),
            onClick = {},
            otherTitles = action.others.toImmutableList(),
        )
    }

    private fun AndroidComposeUiTest<ComponentActivity>.layoutOf(title: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText(title).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }
}
