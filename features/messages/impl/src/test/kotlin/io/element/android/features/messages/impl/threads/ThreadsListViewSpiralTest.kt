/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.threads

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.threads.list.ThreadListItemRow
import io.element.android.features.messages.impl.threads.list.ThreadsListContent
import io.element.android.features.messages.impl.threads.list.ThreadsListEvent
import io.element.android.features.messages.impl.threads.list.ThreadsListPlaceholderRow
import io.element.android.features.messages.impl.threads.list.ThreadsListTags
import io.element.android.features.messages.impl.threads.list.ThreadsListView
import io.element.android.features.messages.impl.threads.list.aThreadListRowItem
import io.element.android.features.messages.impl.threads.list.aThreadsListState
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** The threads list's own pages (decision 357) and their placeholders' size (W10 § 1 rule 3). */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadsListViewSpiralTest : RobolectricTest() {
    @Test
    fun `the failed page's Retry reads again`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ThreadsListEvent>()
        setContent {
            ElementTheme {
                ThreadsListView(
                    state = aThreadsListState(threadCount = 0, content = ThreadsListContent.Failed, hasFailedToLoad = true).copy(eventSink = events),
                    onThreadClick = {},
                    onBackClick = {},
                )
            }
        }
        onNodeWithText(activity!!.getString(CommonStrings.action_retry)).performClick()
        events.assertSingle(ThreadsListEvent.Retry)
    }

    @Test
    fun `the foot's Retry under the rows reads again`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<ThreadsListEvent>()
        setContent {
            ElementTheme {
                ThreadsListView(
                    state = aThreadsListState(threadCount = 1, hasFailedToLoad = true).copy(eventSink = { events += it }),
                    onThreadClick = {},
                    onBackClick = {},
                )
            }
        }
        onNodeWithText(activity!!.getString(CommonStrings.action_retry)).performClick()
        // The list asks for more as it is drawn; the foot's tap is the one Retry
        assertThat(events.filterIsInstance<ThreadsListEvent.Retry>()).hasSize(1)
    }

    @Test
    fun `the placeholders are seen and read only after 250 ms`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setContent {
            ElementTheme {
                ThreadsListView(
                    state = aThreadsListState(threadCount = 0, content = ThreadsListContent.Loading),
                    onThreadClick = {},
                    onBackClick = {},
                )
            }
        }
        val loading = activity!!.getString(CommonStrings.common_loading)
        mainClock.advanceTimeBy(200)
        assertThat(onAllNodesWithContentDescription(loading).fetchSemanticsNodes()).isEmpty()
        mainClock.advanceTimeBy(100)
        assertThat(onAllNodesWithContentDescription(loading).fetchSemanticsNodes()).hasSize(1)
    }

    @Test
    fun `a placeholder row is as high as a thread's row at 100 and 200 percent`() {
        listOf(1f, 2f).forEach { fontScale ->
            runAndroidComposeUiTest<ComponentActivity> {
                mainClock.autoAdvance = false
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale)) {
                        ElementTheme {
                            ThreadListItemRow(threadItem = aThreadListRowItem(), onClick = {})
                            ThreadsListPlaceholderRow()
                        }
                    }
                }
                mainClock.advanceTimeBy(16)
                val row = onNodeWithTag(ThreadsListTags.ROW).getBoundsInRoot()
                val placeholder = onNodeWithTag(ThreadsListTags.PLACEHOLDER_ROW).getBoundsInRoot()
                assertThat(placeholder.bottom - placeholder.top).isEqualTo(row.bottom - row.top)
            }
        }
    }
}
