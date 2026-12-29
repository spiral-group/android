/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Beside a Persian digit a «·» reads as a zero, so «۴ · ۲» as «۴۰۲»: the parts join with the language's separator, as on iOS. */
@OptIn(ExperimentalTestApi::class)
class ListSeparatorTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "fa")
    fun `an agent's chats and tools are a Persian list`() {
        val line = read { chatsAndTools(roomCount = 4, toolCount = 2) }
        assertThat(line.split("\u060C ")).hasSize(2)
        assertThat(line).doesNotContain("\u00B7")
    }

    @Test
    fun `in English they keep the dot`() {
        assertThat(read { chatsAndTools(roomCount = 4, toolCount = 2) }).isEqualTo("4 chats \u00B7 2 tools")
    }

    @Test
    @Config(qualifiers = "fa")
    fun `when a tool works and for whom are a Persian list`() {
        val tool = AgentRoomTool("t", RoomToolKind.Simplify, ToolMoment.Messages, AudienceScope.Anyone, persistentListOf())
        val line = read { agentToolLine(tool)!! }
        assertThat(line.split("\u060C ")).hasSize(2)
        assertThat(line).doesNotContain("\u00B7")
    }

    @Test
    @Config(qualifiers = "fa")
    fun `an activity's details are a Persian list`() = runAndroidComposeUiTest<ComponentActivity> {
        val now = Instant.fromEpochMilliseconds(1_800_000_000_000)
        val row = ActivityRow("1", AN_AGENT_ID, "messenger.reply_in_room", "", ActivityOutcome.Executed, null, null, createdAt = now - 3.hours)
        setContent { ActivityItemRow(ActivityItem(row, agentName = "Agent 2", room = RoomLabel.Named("7 rooms")), now = now) }
        onNode(hasText("Agent 2\u060C ", substring = true) and hasText("\u060C 7 rooms", substring = true)).assertExists()
        onNode(hasText("\u00B7", substring = true)).assertDoesNotExist()
    }

    private fun read(text: @Composable () -> String): String {
        var read = ""
        runAndroidComposeUiTest<ComponentActivity> { setContent { read = text() } }
        return read
    }
}
