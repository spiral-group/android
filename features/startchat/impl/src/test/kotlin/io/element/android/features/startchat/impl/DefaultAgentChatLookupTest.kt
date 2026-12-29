/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.startchat.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.startchat.api.AgentChatAnswer
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.libraries.agents.api.OwnerDmMembership
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeOwnerDmReinvite
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultAgentChatLookupTest {
    private val agent = UserId("@assistant-ann:spiral.md")
    private val ownerDm = RoomId("!owner-dm:spiral.md")

    @Test
    fun `a chat the platform invited the person back to is an invite to accept, before the sync brings it`() = runTest {
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(ownerDm, OwnerDmMembership.Invited) })

        val answer = DefaultAgentChatLookup({ _, _ -> AgentChat.Own(AN_AGENT_ID) }, reinvite).find(agent, waitsForAnInvite = true)

        assertThat(answer).isEqualTo(AgentChatAnswer.Open(ownerDm, isPlatformInvite = true))
        assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
    }

    @Test
    fun `whether the invite is waited for on the device is the caller's to say`() = runTest {
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(ownerDm, OwnerDmMembership.Invited) })
        val lookup = DefaultAgentChatLookup({ _, _ -> AgentChat.Own(AN_AGENT_ID) }, reinvite)

        lookup.find(agent, waitsForAnInvite = false)
        lookup.find(agent, waitsForAnInvite = true)

        assertThat(reinvite.waitsForAnInvite).containsExactly(false, true).inOrder()
    }

    @Test
    fun `a chat the platform says the person is still in, or doesn't say, is no invite`() = runTest {
        for (membership in listOf(OwnerDmMembership.Joined, OwnerDmMembership.Unknown)) {
            val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(ownerDm, membership) })

            val answer = DefaultAgentChatLookup({ _, _ -> AgentChat.Own(AN_AGENT_ID) }, reinvite).find(agent, waitsForAnInvite = true)

            assertThat(answer).isEqualTo(AgentChatAnswer.Open(ownerDm, isPlatformInvite = false))
        }
    }

    @Test
    fun `a chat found on the device is opened as it is, nothing asked of the platform`() = runTest {
        val reinvite = FakeOwnerDmReinvite()

        val answer = DefaultAgentChatLookup({ _, _ -> AgentChat.Found(ownerDm) }, reinvite).find(agent, waitsForAnInvite = true)

        assertThat(answer).isEqualTo(AgentChatAnswer.Open(ownerDm, isPlatformInvite = false))
        assertThat(reinvite.asked).isEmpty()
    }

    @Test
    fun `a re-invite the platform refused says why and whether a retry can help`() = runTest {
        val words = SpiralStrings.screen_feed_author_chat_failed
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Failed(words, canRetry = true) })

        val answer = DefaultAgentChatLookup({ _, _ -> AgentChat.Own(AN_AGENT_ID) }, reinvite).find(agent, waitsForAnInvite = true)

        val error = (answer as AgentChatAnswer.Failed).error as AgentChatNotGivenBackException
        assertThat(error.messageResId).isEqualTo(words)
        assertThat(error.canRetry).isTrue()
    }

    @Test
    fun `someone else's agent, or no agent of this platform, is no answer, found as with a person`() = runTest {
        val lookup = DefaultAgentChatLookup({ _, _ -> AgentChat.NotOurs }, FakeOwnerDmReinvite())

        assertThat(lookup.find(UserId("@agent-bob:other.org"), waitsForAnInvite = true)).isNull()
        assertThat(lookup.find(UserId("@bob:spiral.md"), waitsForAnInvite = true)).isNull()
    }
}
