/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.R
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.ImmutableList
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.math.abs
import androidx.compose.material3.R as M3R

@Config(qualifiers = "w360dp-h640dp")
class SpiralTabBarTest : RobolectricTest() {
    @Test
    fun `every tab is a tab with its name, and only the selected one is selected`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(selectedTab = HomeTab.Feed)
        val names = mapOf(
            HomeTab.Chats to R.string.screen_home_tab_chats,
            HomeTab.Feed to SpiralStrings.screen_home_tab_feed,
            HomeTab.Agents to SpiralStrings.screen_home_tab_agents,
            HomeTab.Settings to CommonStrings.common_settings,
        )
        names.forEach { (tab, name) ->
            onNodeWithTag(tab.testTag)
                .assertContentDescriptionEquals(activity!!.getString(name))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .run { if (tab == HomeTab.Feed) assertIsSelected() else assertIsNotSelected() }
        }
        onNodeWithTag(HomeTab.Chats.testTag).assert(!SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `the badge is the state of the tab, with its whole number, and nothing of its own`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(tabs = aHomeTabItemList(listOf(HomeTab.Chats), badgeCount = 130))
        onNodeWithTag(HomeTab.Chats.testTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "130"))
        onNodeWithText("99+").assertDoesNotExist()
    }

    @Test
    fun `the button is there only on the tabs that have one`() = runAndroidComposeUiTest<ComponentActivity> {
        var selectedTab by mutableStateOf(HomeTab.Chats)
        setContent {
            SpiralTabBar(
                tabs = aHomeTabItemList(),
                selectedTab = selectedTab,
                currentUser = aMatrixUser(),
                onTabClick = {},
                onFabClick = {},
            )
        }
        val label = activity!!.getString(CommonStrings.action_start_chat)
        listOf(
            HomeTab.Chats to true,
            HomeTab.Agents to false,
            HomeTab.Feed to true,
            HomeTab.Settings to false,
        ).forEach { (tab, hasButton) ->
            selectedTab = tab
            waitForIdle()
            if (hasButton) onNodeWithContentDescription(label).assertExists() else onNodeWithContentDescription(label).assertDoesNotExist()
            onAllNodesWithTag(TestTags.floatingActionButton.value).fetchSemanticsNodes().let {
                assertThat(it).hasSize(if (hasButton) 1 else 0)
            }
        }
    }

    @Test
    fun `the tab that was tapped keeps its node when the button leaves, so that the focus stays on it`() = runAndroidComposeUiTest<ComponentActivity> {
        var selectedTab by mutableStateOf(HomeTab.Chats)
        setContent {
            SpiralTabBar(
                tabs = aHomeTabItemList(),
                selectedTab = selectedTab,
                currentUser = aMatrixUser(),
                onTabClick = { selectedTab = it },
                onFabClick = {},
            )
        }
        val before = onNodeWithTag(HomeTab.Settings.testTag).fetchSemanticsNode().id
        onNodeWithTag(HomeTab.Settings.testTag).performClick()
        onNodeWithTag(HomeTab.Settings.testTag).assertIsSelected()
        assertThat(onNodeWithTag(HomeTab.Settings.testTag).fetchSemanticsNode().id).isEqualTo(before)
    }

    @Test
    fun `the bar stands at the same height with and without the button`() = runAndroidComposeUiTest<ComponentActivity> {
        var selectedTab by mutableStateOf(HomeTab.Chats)
        setContent {
            SpiralTabBar(
                tabs = aHomeTabItemList(),
                selectedTab = selectedTab,
                currentUser = aMatrixUser(),
                onTabClick = {},
                onFabClick = {},
            )
        }
        val before = onNodeWithTag(HomeTab.Settings.testTag).getBoundsInRoot().top
        selectedTab = HomeTab.Settings
        waitForIdle()
        assertThat(onNodeWithTag(HomeTab.Settings.testTag).getBoundsInRoot().top).isEqualTo(before)
    }

    @Test
    fun `the bar slides when the button leaves and when it comes, and the button that leaves is no button`() = runAndroidComposeUiTest<ComponentActivity> {
        var selectedTab by mutableStateOf(HomeTab.Chats)
        val onFabClick = lambdaRecorder<HomeTabFab, Unit> {}
        setContent {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SpiralTabBar(
                    tabs = aHomeTabItemList(),
                    selectedTab = selectedTab,
                    currentUser = aMatrixUser(),
                    onTabClick = {},
                    onFabClick = onFabClick,
                )
            }
        }
        fun left() = onNodeWithTag(HomeTab.Chats.testTag).getBoundsInRoot().left.value
        val withButton = left()
        mainClock.autoAdvance = false
        selectedTab = HomeTab.Settings
        Snapshot.sendApplyNotifications()
        waitForIdle()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        assertThat(left()).isWithin(2f).of(withButton)
        onNodeWithContentDescription(activity!!.getString(CommonStrings.action_start_chat)).assertDoesNotExist()
        onNodeWithTag(TestTags.floatingActionButton.value).assertDoesNotExist()
        val leaving = List(20) {
            mainClock.advanceTimeByFrame()
            left()
        }
        assertSlides(withButton, leaving)
        val withoutButton = leaving.last()
        // Half of the button and its gap
        assertThat(withoutButton - withButton).isWithin(1f).of(32f)
        selectedTab = HomeTab.Chats
        Snapshot.sendApplyNotifications()
        waitForIdle()
        val coming = List(25) {
            mainClock.advanceTimeByFrame()
            left()
        }
        assertSlides(withoutButton, coming)
        assertThat(coming.last()).isWithin(1f).of(withButton)
        onNodeWithTag(TestTags.floatingActionButton.value).performClick()
        onFabClick.assertions().isCalledOnce()
    }

    @Test
    fun `with the system's animations off the bar is in place at once`() = runAndroidComposeUiTest<ComponentActivity>(
        effectContext = object : MotionDurationScale {
            override val scaleFactor = 0f
        },
    ) {
        var selectedTab by mutableStateOf(HomeTab.Chats)
        setContent {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SpiralTabBar(
                    tabs = aHomeTabItemList(),
                    selectedTab = selectedTab,
                    currentUser = aMatrixUser(),
                    onTabClick = {},
                    onFabClick = {},
                )
            }
        }
        fun left() = onNodeWithTag(HomeTab.Chats.testTag).getBoundsInRoot().left.value
        val withButton = left()
        mainClock.autoAdvance = false
        selectedTab = HomeTab.Settings
        Snapshot.sendApplyNotifications()
        waitForIdle()
        repeat(4) { mainClock.advanceTimeByFrame() }
        assertThat(left() - withButton).isWithin(1f).of(32f)
        mainClock.advanceTimeBy(1_000)
        assertThat(left() - withButton).isWithin(1f).of(32f)
    }

    @Test
    fun `a badge leaves the glyph in sight and stays in the bar`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(tabs = aHomeTabItemList(listOf(HomeTab.Chats), badgeCount = 130))
        val item = onNodeWithTag(HomeTab.Chats.testTag).getBoundsInRoot()
        val badge = onNodeWithTag(TAB_BADGE_TEST_TAG, useUnmergedTree = true).getBoundsInRoot()
        val centerX = (item.left + item.right) / 2
        val centerY = (item.top + item.bottom) / 2
        // The glyph is 20 dp across: at most its last 8 dp to the side, and a bit more than its upper quarter
        assertThat((badge.left - centerX).value).isAtLeast(2f)
        assertThat((badge.bottom - centerY).value).isAtMost(-1f)
        // The toolbar has 8 dp above the items, and cuts what is over it
        assertThat((item.top - badge.top).value).isAtMost(8f)
    }

    private fun assertSlides(start: Float, positions: List<Float>) {
        val steps = (listOf(start) + positions).zipWithNext { a, b -> b - a }
        val isForward = positions.last() > start
        assertThat(steps.all { if (isForward) it >= 0f else it <= 0f }).isTrue()
        // A jump would be all of the way in one frame
        assertThat(steps.maxOf { abs(it) }).isLessThan(12f)
        assertThat(steps.count { it != 0f }).isGreaterThan(6)
    }

    @Test
    fun `clicks are told, the selected tab's too`() = runAndroidComposeUiTest<ComponentActivity> {
        val onTabClick = lambdaRecorder<HomeTab, Unit> {}
        val onFabClick = lambdaRecorder<HomeTabFab, Unit> {}
        val tabs = aHomeTabItemList()
        setTabBar(tabs = tabs, onTabClick = onTabClick, onFabClick = onFabClick)
        onNodeWithTag(HomeTab.Agents.testTag).performClick()
        onNodeWithTag(HomeTab.Chats.testTag).performClick()
        onTabClick.assertions().isCalledExactly(2).withSequence(listOf(value(HomeTab.Agents)), listOf(value(HomeTab.Chats)))
        onNodeWithTag(TestTags.floatingActionButton.value).performClick()
        onFabClick.assertions().isCalledOnce().with(value(tabs.first().fab))
    }

    @Test
    fun `the tabs are read in the order of the bar, then the button`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar()
        val tabs = onAllNodes(isSelectable()).fetchSemanticsNodes()
        assertThat(tabs.map { it.config[SemanticsProperties.TestTag] }).isEqualTo(HomeTab.entries.map { it.testTag })
        assertThat(onNodeWithTag(TestTags.floatingActionButton.value).getBoundsInRoot().left)
            .isGreaterThan(onNodeWithTag(HomeTab.Settings.testTag).getBoundsInRoot().right)
    }

    @Test
    fun `four tabs and the button fit at 360 dp, with a gap between the tabs`() = runAndroidComposeUiTest<ComponentActivity> {
        setCenteredTabBar()
        assertFits(width = 360, gap = 4)
    }

    @Config(qualifiers = "w320dp-h640dp")
    @Test
    fun `four tabs and the button fit at 320 dp, without a gap`() = runAndroidComposeUiTest<ComponentActivity> {
        setCenteredTabBar()
        assertFits(width = 320, gap = 0)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertFits(width: Int, gap: Int) {
        val tabs = HomeTab.entries.map { onNodeWithTag(it.testTag).getBoundsInRoot() }
        // The toolbar's edge is 8 dp before the first tab at least
        assertThat((tabs.first().left - 8.dp).value).isAtLeast(8f)
        assertThat(onNodeWithTag(TestTags.floatingActionButton.value).getBoundsInRoot().right).isAtMost((width - 8).dp)
        tabs.zipWithNext { left, right -> assertThat((right.left - left.right).value).isWithin(0.6f).of(gap.toFloat()) }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setCenteredTabBar() {
        setContent {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SpiralTabBar(
                    tabs = aHomeTabItemList(),
                    selectedTab = HomeTab.Chats,
                    currentUser = aMatrixUser(),
                    onTabClick = {},
                    onFabClick = {},
                )
            }
        }
    }

    @Test
    fun `a screen reader meets each tab once, and its long press shows the tab's name`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(selectedTab = HomeTab.Settings)
        mainClock.autoAdvance = false
        // No other node to stop on: before, Material's tooltip put an unlabelled long-click node around every tab
        val longClickable = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).fetchSemanticsNodes()
        assertThat(longClickable.map { it.config[SemanticsProperties.TestTag] }).containsExactlyElementsIn(HomeTab.entries.map { it.testTag })
        val chats = onNodeWithTag(HomeTab.Chats.testTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        val longClick = chats.fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertThat(longClick.label).isEqualTo(activity!!.getString(M3R.string.m3c_tooltip_long_press_label))
        val name = activity!!.getString(R.string.screen_home_tab_chats)
        onNodeWithText(name).assertDoesNotExist()
        chats.performSemanticsAction(SemanticsActions.OnLongClick)
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(name).assertExists()
    }

    @Test
    fun `the keyboard's focus shows the tab's name, and Esc hides it`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(selectedTab = HomeTab.Settings)
        mainClock.autoAdvance = false
        val name = activity!!.getString(R.string.screen_home_tab_chats)
        onNodeWithText(name).assertDoesNotExist()
        onNodeWithTag(HomeTab.Chats.testTag).requestFocus()
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(name).assertExists()
        onNodeWithTag(HomeTab.Chats.testTag).performKeyInput { pressKey(Key.Escape) }
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(name).assertDoesNotExist()
    }

    @Test
    fun `the name leaves with the keyboard's focus, and the next tab's shows`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(selectedTab = HomeTab.Settings)
        mainClock.autoAdvance = false
        val chats = activity!!.getString(R.string.screen_home_tab_chats)
        val feed = activity!!.getString(SpiralStrings.screen_home_tab_feed)
        onNodeWithTag(HomeTab.Chats.testTag).requestFocus()
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(chats).assertExists()
        onNodeWithTag(HomeTab.Feed.testTag).requestFocus()
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(chats).assertDoesNotExist()
        onNodeWithText(feed).assertExists()
    }

    @Test
    fun `a mouse over a tab shows its name until it leaves`() = runAndroidComposeUiTest<ComponentActivity> {
        setTabBar(selectedTab = HomeTab.Settings)
        mainClock.autoAdvance = false
        val name = activity!!.getString(R.string.screen_home_tab_chats)
        onNodeWithTag(HomeTab.Chats.testTag).performMouseInput { enter(center) }
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(name).assertExists()
        // Longer than a shown tooltip's 1.5 s: a mouse over it keeps it
        mainClock.advanceTimeBy(2_000)
        onNodeWithText(name).assertExists()
        // Off the tab, still over the window (a window's own hover exit waits on the next event)
        onNodeWithTag(HomeTab.Chats.testTag).performMouseInput { moveTo(center + Offset(0f, 300f)) }
        mainClock.advanceTimeBy(TOOLTIP_FADE_MILLIS)
        onNodeWithText(name).assertDoesNotExist()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setTabBar(
        tabs: ImmutableList<HomeTabItem> = aHomeTabItemList(),
        selectedTab: HomeTab = HomeTab.Chats,
        onTabClick: (HomeTab) -> Unit = { lambdaError() },
        onFabClick: (HomeTabFab) -> Unit = { lambdaError() },
    ) {
        setContent {
            SpiralTabBar(
                tabs = tabs,
                selectedTab = selectedTab,
                currentUser = aMatrixUser(),
                onTabClick = onTabClick,
                onFabClick = onFabClick,
            )
        }
    }

    private companion object {
        // Long enough for the tooltip's fade, short of its 1.5 s on screen
        const val TOOLTIP_FADE_MILLIS = 400L
    }
}
