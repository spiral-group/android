/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.seen

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemTypingNotificationModel
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Test

/** What the live timeline's screen tells "New": the end, the rows on screen, where it opens (W3 § 3.3, § 3.6, § 3.7). */
@OptIn(ExperimentalTestApi::class)
class TimelineSeenEffectsTest : RobolectricTest() {
    @Test
    fun `at the end - the newest row at the bottom, within the tolerance, a typing row below it doesn't count`() {
        val rows = listOf(event(0), event(1))
        assertThat(isAtEnd(0, 0, rows, tolerancePx = 2f)).isTrue()
        assertThat(isAtEnd(0, 2, rows, tolerancePx = 2f)).isTrue()
        assertThat(isAtEnd(0, 3, rows, tolerancePx = 2f)).isFalse()
        assertThat(isAtEnd(1, 0, rows, tolerancePx = 2f)).isFalse()
        val typing = listOf(TimelineItem.Virtual(UniqueId("typing"), TimelineItemTypingNotificationModel)) + rows
        assertThat(isAtEnd(1, 0, typing, tolerancePx = 2f)).isTrue()
        assertThat(isAtEnd(2, 0, typing, tolerancePx = 2f)).isFalse()
    }

    @Test
    fun `rows on screen - the newest wholly above the bottom, a fold by its newest event, the marker below`() = runAndroidComposeUiTest<ComponentActivity> {
        val fold = TimelineItem.GroupedEvents(UniqueId("fold"), persistentListOf(event(10), event(11)), persistentListOf())
        val items = (listOf(event(0), fold, marker()) + (3 until 40).map(::event)).toImmutableList()
        val state = LazyListState()
        lateinit var scope: CoroutineScope
        var rowPx = 0
        setContent {
            scope = rememberCoroutineScope()
            rowPx = with(LocalDensity.current) { ROW_DP.dp.roundToPx() }
            Rows(state, items)
        }
        waitForIdle()
        assertThat(state.layoutInfo.visibleRows(items)).isEqualTo(VisibleRows(UniqueId("row-0"), isMarkerOnScreenOrBelow = true))
        // The newest row half under the bottom edge doesn't count: the fold does, by its newest event
        runOnIdle { scope.launch { state.scrollToItem(0, rowPx / 2) } }
        waitForIdle()
        assertThat(state.layoutInfo.visibleRows(items).newestRowId).isEqualTo(UniqueId("row-11"))
        // Far up: the marker is below what is on screen
        runOnIdle { scope.launch { state.scrollToItem(30) } }
        waitForIdle()
        assertThat(state.layoutInfo.visibleRows(items)).isEqualTo(VisibleRows(UniqueId("row-30"), isMarkerOnScreenOrBelow = true))
    }

    @Test
    fun `rows on screen - a marker far above is not on screen`() = runAndroidComposeUiTest<ComponentActivity> {
        val items = ((0 until 30).map(::event) + marker() + (31 until 40).map(::event)).toImmutableList()
        val state = LazyListState()
        setContent { Rows(state, items) }
        waitForIdle()
        assertThat(state.layoutInfo.visibleRows(items).isMarkerOnScreenOrBelow).isFalse()
    }

    @Test
    fun `opening - a far row goes right under the top padding, a near one stays at the end`() = runAndroidComposeUiTest<ComponentActivity> {
        val items = (0 until 40).map(::event).toImmutableList()
        val state = LazyListState()
        lateinit var scope: CoroutineScope
        var topPx = 0
        setContent {
            scope = rememberCoroutineScope()
            topPx = with(LocalDensity.current) { TOP_DP.dp.roundToPx() }
            Rows(state, items)
        }
        waitForIdle()
        var isAway: Boolean? = null
        runOnIdle { scope.launch { isAway = state.placeAtTop(2, topPx, OwnScrolls()) } }
        waitForIdle()
        assertThat(isAway).isFalse()
        assertThat(state.firstVisibleItemIndex).isEqualTo(0)
        runOnIdle { scope.launch { isAway = state.placeAtTop(30, topPx, OwnScrolls()) } }
        waitForIdle()
        assertThat(isAway).isTrue()
        val placed = state.layoutInfo.visibleItemsInfo.single { it.index == 30 }
        val top = state.layoutInfo.viewportEndOffset - topPx
        assertThat(placed.offset + placed.size).isIn(top - 1..top + 1)
    }

    @Test
    fun `the person's scroll is any scroll but the timeline's own`() = runAndroidComposeUiTest<ComponentActivity> {
        val items = (0 until 40).map(::event).toImmutableList()
        val state = LazyListState()
        val ownScrolls = OwnScrolls()
        var personScrolls = 0
        lateinit var scope: CoroutineScope
        var topPx = 0
        setContent {
            scope = rememberCoroutineScope()
            topPx = with(LocalDensity.current) { TOP_DP.dp.roundToPx() }
            Rows(state, items)
            ReportPersonScrolls(state, ownScrolls) { personScrolls++ }
        }
        waitForIdle()
        // The opening's placement, a jump or following the end: ours
        runOnIdle { scope.launch { state.placeAtTop(30, topPx, ownScrolls) } }
        waitForIdle()
        runOnIdle { scope.launch { ownScrolls.run { state.animateScrollToItem(0) } } }
        waitForIdle()
        assertThat(personScrolls).isEqualTo(0)
        // TalkBack's scroll action, as a keyboard's or a wheel's: the person's
        onNodeWithTag(LIST_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -300f) }
        waitForIdle()
        assertThat(personScrolls).isEqualTo(1)
        runOnIdle { scope.launch { state.animateScrollToItem(5) } }
        waitForIdle()
        assertThat(personScrolls).isEqualTo(2)
    }

    @Composable
    private fun Rows(state: LazyListState, items: ImmutableList<TimelineItem>) {
        LazyColumn(
            state = state,
            reverseLayout = true,
            contentPadding = PaddingValues(top = TOP_DP.dp),
            modifier = Modifier.height(VIEWPORT_DP.dp).testTag(LIST_TAG),
        ) {
            items(items, key = { it.identifier().value }) {
                Box(Modifier.fillMaxWidth().height(ROW_DP.dp))
            }
        }
    }

    private companion object {
        const val ROW_DP = 50
        const val TOP_DP = 64
        const val VIEWPORT_DP = 400
        const val LIST_TAG = "list"

        fun event(n: Int): TimelineItem.Event = aTimelineItemEvent().copy(id = UniqueId("row-$n"))

        fun marker() = TimelineItem.Virtual(UniqueId("marker"), TimelineItemReadMarkerModel)
    }
}
