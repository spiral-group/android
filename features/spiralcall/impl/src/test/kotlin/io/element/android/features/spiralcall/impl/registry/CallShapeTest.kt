/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.room.aRoomInfo
import org.junit.Test

/** A call's scope and ring from the room and its joined hinted agents (docs/DESIGNS/assistants-functional-members.md § 5). */
class CallShapeTest {
    @Test
    fun `a private group of eight people and their hinted agent rings, the agent left off the ring limit`() {
        val info = aRoomInfo(isPublic = false, joinedMembersCount = 9)
        assertThat(callShape(info, activeAgentHints = 1, ownUserId = A_SESSION_ID)).isEqualTo(CallShape(CallScope.GROUP, FreshCall.RING))
        // Nine people, or an agent the hint doesn't name (an old room), are over the limit: a notification
        assertThat(callShape(info, activeAgentHints = 0, ownUserId = A_SESSION_ID).freshCall).isEqualTo(FreshCall.NOTIFICATION)
    }

    @Test
    fun `a named chat with my hinted assistant is the assistant's call, without heroes`() {
        val info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList())
        assertThat(callShape(info, activeAgentHints = 1, ownUserId = A_SESSION_ID).scope).isEqualTo(CallScope.ASSISTANT)
    }

    @Test
    fun `a chat of two people with a hinted agent is theirs`() {
        val info = aRoomInfo(isDm = true, joinedMembersCount = 3, heroes = listOf(MatrixUser(UserId("@bob:server.org"))))
        assertThat(callShape(info, activeAgentHints = 1, ownUserId = A_SESSION_ID)).isEqualTo(CallShape(CallScope.DIRECT, FreshCall.RING))
    }
}
