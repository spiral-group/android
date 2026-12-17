/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class ActivityTextTest {
    @Test
    fun `the activity reason vectors`() {
        val vectors = vectors("activity_reason.json", "5b42b28f96f5807e0ed6b9c00efd0917c8e49ccc1dfbf3795934ed83f85197fb")
        for (vector in vectors) {
            val capability = checkNotNull(vector.text("capability"))
            val reason = ActivityReasonText.of(checkNotNull(vector.text("reason")), capability)
            assertWithMessage("reason of $vector").that(reason?.key).isEqualTo(vector.text("text"))
            vector.text("action")?.let {
                assertWithMessage("action of $vector").that(ActivityActionText.of(capability).key).isEqualTo(it)
            }
        }
        assertWithMessage("vectors").that(vectors).hasSize(6)
    }

    @Test
    fun `the tables have every row, and what they don't know has no name of the server's`() {
        assertThat(ActivityActionText.byCapability).hasSize(39)
        assertThat(ActivityActionText.entries).hasSize(38)
        assertThat(ActivityActionText.byCapability.values.toSet() + ActivityActionText.Other).containsExactlyElementsIn(ActivityActionText.entries)
        assertThat(ActivityReasonText.byCode).hasSize(37)
        assertThat(ActivityActionText.of("made.up")).isEqualTo(ActivityActionText.Other)
        assertThat(ActivityReasonText.of("made_up", "messenger.reply_in_room")).isNull()
        // The platform's newer reasons, all worded by iOS
        assertThat(ActivityReasonText.of("e2ee_state_unknown", "messenger.reply_in_room")).isEqualTo(ActivityReasonText.E2eeStateUnknown)
        assertThat(ActivityReasonText.of("owner_dm_unreachable", "messenger.notice_in_room")).isEqualTo(ActivityReasonText.OwnerDmUnreachable)
        assertThat(ActivityReasonText.of("agent_not_joined", "messenger.reply_in_room")).isEqualTo(ActivityReasonText.AgentNotJoined)
        assertThat(ActivityReasonText.of("tool_member_unavailable", "tool.disable")).isEqualTo(ActivityReasonText.ToolMemberUnavailable)
        assertThat((ActivityActionText.entries.map { it.key } + ActivityReasonText.entries.map { it.key }).toSet()).hasSize(38 + 37)
    }
}
