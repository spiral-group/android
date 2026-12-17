/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class AgentRoomTitleTest {
    @Test
    fun `the room title vectors`() {
        val vectors = vectors("room_title.json", "1ae5a5d690d50a991121eba21f062434ef878370bc42bbd41bf1c5de52b6d238")
        for (vector in vectors) {
            val title = agentRoomTitle(
                roomId = checkNotNull(vector.text("roomId")),
                ownerDmId = vector.text("ownerDm"),
                isDm = vector.text("kind") == "dm",
                agentName = "Ann · assistant",
                deviceName = vector.text("device"),
                serverName = vector.text("server"),
            )
            val text = when (title) {
                is AgentRoomTitle.Name -> title.name
                AgentRoomTitle.NoName -> "key:common_no_room_name"
                AgentRoomTitle.OwnerDm -> "key:screen_agent_room_owner_dm"
            }
            assertWithMessage("title of $vector").that(text).isEqualTo(vector.text("title"))
        }
        assertWithMessage("vectors").that(vectors).hasSize(6)
    }

    @Test
    fun `a room's id is no name`() {
        assertThat(deviceRoomName("!a:s", "!a:s")).isNull()
        assertThat(deviceRoomName("!a:s", "  ")).isNull()
        assertThat(deviceRoomName("!a:s", null)).isNull()
        assertThat(deviceRoomName("!a:s", " Family ")).isEqualTo("Family")
    }
}
