/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.detail

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.impl.anAgent
import io.element.android.features.roomtools.impl.anOthersTool
import io.element.android.features.roomtools.impl.anOwnTool
import io.element.android.features.roomtools.impl.common.RoomPeople
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import org.junit.Test

class ToolDetailTest {
    @Test
    fun `the page is made of the public slice only, whatever the read carried`() {
        val carried = anOwnTool("secret-id", ToolParams.Custom("private words"), ToolTrigger.OnMessage(AudienceScope.SpecificSenders(listOf("@x:s"))))
        val stripped = carried.copy(id = null, params = null, trigger = null)
        val agent = anAgent(isMine = false, owner = "@alice:matrix.org")

        val detail = ToolDetail.of(carried, agent, RoomPeople(emptyMap()), FakeRoomToolsRules())

        assertThat(detail).isEqualTo(ToolDetail.of(stripped, agent, RoomPeople(emptyMap()), FakeRoomToolsRules()))
        assertThat(detail.toString()).doesNotContain("private words")
        assertThat(detail.toString()).doesNotContain("secret-id")
        assertThat(detail.kind).isEqualTo(RoomToolKind.Custom)
        assertThat(detail.moment).isEqualTo(ToolMoment.Messages)
        assertThat(detail.ownerName).isEqualTo("alice")
    }

    @Test
    fun `a trigger newer than this build has no When, and a company agent no owner`() {
        // The read's own word for the moment: none for a trigger newer than this build
        val tool = anOwnTool("t", ToolParams.Simplify).copy(triggerKind = "on_dream", moment = null)

        val detail = ToolDetail.of(tool, anAgent(owner = null), RoomPeople(emptyMap()), FakeRoomToolsRules())

        assertThat(detail.moment).isNull()
        assertThat(detail.ownerName).isNull()
    }

    @Test
    fun `an agent whose Matrix id doesn't parse keeps its page, with no profile to open and its owner named from the id as sent`() {
        val agent = anAgent(matrixUserId = "agent juno", owner = "alice")

        val detail = ToolDetail.of(anOthersTool(RoomToolKind.Simplify), agent, RoomPeople(emptyMap()), FakeRoomToolsRules())

        assertThat(detail.agent.matrixUserId).isEqualTo("agent juno")
        assertThat(detail.agent.userId).isNull()
        assertThat(detail.ownerName).isEqualTo("alice")
    }
}
