/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.talkBackStops
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AgentsTabViewTest : RobolectricTest() {
    private val scope = object : HomeTabScope {
        override val bottomBarPadding = PaddingValues()
        override val reselections = emptyFlow<Unit>()
        override fun open(route: HomeRoute) = Unit
    }

    @Test
    fun `tapping an agent opens its page, the bell the hub`() = runAndroidComposeUiTest<ComponentActivity> {
        val card = anAgentCard()
        val opened = mutableListOf<AgentCard>()
        var bellClicks = 0
        setContent {
            AgentsTabView(
                state = anAgentsTabState(content = AgentsTabContent.Loaded(persistentListOf(AgentsTabRow.Agent(card)))),
                scope = scope,
                onAgentClick = { opened += it },
                onBellClick = { bellClicks++ },
            )
        }
        onNodeWithTag(TestTags.spiralAgentsRow.value).performClick()
        onNodeWithTag(TestTags.spiralAgentsBell.value).performClick()
        assertThat(opened).containsExactly(card)
        assertThat(bellClicks).isEqualTo(1)
    }

    @Test
    fun `the bell is named, and has no counter at 0 or before the first read`() = runAndroidComposeUiTest<ComponentActivity> {
        val title = activity!!.getString(SpiralStrings.screen_notifications_hub_title)
        var count by mutableStateOf<Int?>(null)
        setContent { AgentsTabView(state = anAgentsTabState(pendingCount = count), scope = scope, onAgentClick = {}, onBellClick = {}) }
        onNode(hasContentDescription(title)).assertExists()
        onAllNodes(hasText("0")).assertCountEquals(0)
        count = 0
        waitForIdle()
        onAllNodes(hasText("0")).assertCountEquals(0)
        count = 3
        waitForIdle()
        onAllNodes(hasText("3")).assertCountEquals(1)
    }

    @Test
    fun `the failure's Retry and the rows that read again send Retry`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgentsTabEvent>()
        setContent {
            AgentsTabView(
                state = anAgentsTabState(content = AgentsTabContent.Failure, eventSink = events),
                scope = scope,
                onAgentClick = {},
                onBellClick = {},
            )
        }
        onNodeWithTag(TestTags.spiralAgentsRetry.value).performClick()
        events.assertSingle(AgentsTabEvent.Retry)
    }

    @Test
    fun `the assistant on its way and a space that failed read again when tapped`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgentsTabEvent>()
        setContent {
            AgentsTabView(
                state = anAgentsTabState(
                    content = AgentsTabContent.Loaded(persistentListOf(AgentsTabRow.AssistantPending, AgentsTabRow.SpaceFailed("space"))),
                    eventSink = events,
                ),
                scope = scope,
                onAgentClick = {},
                onBellClick = {},
            )
        }
        onNode(hasText(activity!!.getString(SpiralStrings.screen_agent_spaces_assistant_pending))).performClick()
        onNode(hasText(activity!!.getString(SpiralStrings.screen_agent_space_error_title))).performClick()
        events.assertList(listOf(AgentsTabEvent.Retry, AgentsTabEvent.Retry))
    }

    @Test
    fun `while loading there are no rows yet, and one Loading for a screen reader`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AgentsTabView(state = anAgentsTabState(content = AgentsTabContent.Loading), scope = scope, onAgentClick = {}, onBellClick = {}) }
        val loading = activity!!.getString(CommonStrings.common_loading)
        onAllNodes(hasContentDescription(loading)).assertCountEquals(1)
        onAllNodesWithTag(TestTags.spiralAgentsRow.value).assertCountEquals(0)
    }

    @Test
    fun `TalkBack reads the title and the bell before the agents`() = runAndroidComposeUiTest<ComponentActivity> {
        val card = anAgentCard()
        setContent {
            AgentsTabView(
                state = anAgentsTabState(content = AgentsTabContent.Loaded(persistentListOf(AgentsTabRow.Agent(card)))),
                scope = scope,
                onAgentClick = {},
                onBellClick = {},
            )
        }
        val stops = talkBackStops()
        val title = activity!!.getString(SpiralStrings.screen_agent_spaces_title)
        val bell = activity!!.getString(SpiralStrings.screen_notifications_hub_title)
        assertThat(stops.take(2)).containsExactly(title, bell).inOrder()
        assertThat(stops.drop(2).first()).contains(card.displayName)
    }
}
