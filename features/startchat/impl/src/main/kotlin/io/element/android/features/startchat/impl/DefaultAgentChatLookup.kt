/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.startchat.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.startchat.api.AgentChatAnswer
import io.element.android.features.startchat.api.AgentChatLookup
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.libraries.agents.api.OwnerDmMembership
import io.element.android.libraries.agents.api.OwnerDmReinvite
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.api.WithinDeadline
import io.element.android.libraries.agents.api.withinMessageDeadline
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlin.time.TimeSource

/**
 * [AgentChatLookup]: an agent's chat is the server's to create, once; a second room would be lost on it (W5 § 4, § 12.1). The person's own
 * agent's chat they left or declined, or in which the agent can't reach them, the platform invites them back to, as iOS's Message does
 * (1.0.4 defect 5; `DECISIONS.md` 2026-11-30).
 */
@ContributesBinding(SessionScope::class)
class DefaultAgentChatLookup(
    private val agentChats: AgentChats,
    private val ownerDmReinvite: OwnerDmReinvite,
    // Message's deadline; virtual in tests
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : AgentChatLookup {
    override suspend fun find(agent: UserId, waitsForAnInvite: Boolean): AgentChatAnswer? {
        if (SpiralAgentId.kind(agent.value) == null) return null
        // One deadline for the whole of it, the re-invite included, as iOS's Message: past it the person is told the chat couldn't open
        val answer = withinMessageDeadline<AgentChatAnswer?>(timeSource) { deadline ->
            when (val chat = agentChats.find(agent, deadline)) {
                is AgentChat.Found -> AgentChatAnswer.Open(chat.roomId)
                AgentChat.NotOurs -> null
                is AgentChat.Own -> when (val back = ownerDmReinvite.reinvite(chat.agentId, deadline, waitsForAnInvite)) {
                    is OwnerDmReinviteResult.Room -> AgentChatAnswer.Open(back.roomId, isPlatformInvite = back.membership == OwnerDmMembership.Invited)
                    is OwnerDmReinviteResult.Failed -> AgentChatAnswer.Failed(AgentChatNotGivenBackException(back.messageResId, back.canRetry))
                }
                AgentChat.NeverCreated -> AgentChatAnswer.Failed(AgentChatNotCreatedException())
            }
        }
        return when (answer) {
            is WithinDeadline.Done -> answer.value
            WithinDeadline.Passed -> AgentChatAnswer.Failed(AgentChatNotGivenBackException(SpiralStrings.screen_feed_author_chat_failed, canRetry = true))
        }
    }
}
