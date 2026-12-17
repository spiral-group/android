/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.matrix.api.core.UserId
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class AssistantInviteTest {
    @Test
    fun `the assistant invite vectors`() {
        val vectors = vectors("assistant_invite.json", "3f802f5faca0345d948f5478ea839d0ad91ce2fd61bceb24d5e608f88feb46d5")
        for (vector in vectors) {
            val invite = AssistantInvite.of(
                inviterId = vector.text("inviter"),
                isDirect = checkNotNull(vector.flag("direct")),
                ownership = ownership(checkNotNull(vector.text("ownership"))),
                isRechecked = vector.flag("rechecked") ?: false,
                unconfirmedFor = vector.number("ageMs")?.milliseconds,
            )
            val state = when (invite) {
                AssistantInvite.None -> "None"
                AssistantInvite.Own -> "Own"
                AssistantInvite.Undetermined -> "Undetermined"
                is AssistantInvite.Unconfirmed -> if (invite.isReading) "Unconfirmed(reading)" else "Unconfirmed(idle)"
            }
            assertWithMessage("state of $vector").that(state).isEqualTo(vector.text("state"))
        }
        assertWithMessage("vectors").that(vectors).hasSize(13)
    }

    @Test
    fun `only an invite known not to be the assistant's is declined, or with a warning one that can't be told`() {
        val unconfirmed = listOf(AssistantInvite.Unconfirmed(isReading = true), AssistantInvite.Unconfirmed(isReading = false))
        assertThat((unconfirmed + AssistantInvite.Own).none { it.allowsDecline || it.declineNeedsWarning }).isTrue()
        assertThat(AssistantInvite.None.allowsDecline).isTrue()
        assertThat(AssistantInvite.None.declineNeedsWarning).isFalse()
        assertThat(AssistantInvite.Undetermined.allowsDecline).isTrue()
        assertThat(AssistantInvite.Undetermined.declineNeedsWarning).isTrue()
    }

    @Test
    fun `someone else's that is read again ends in the bound like any unknown`() {
        val invite = AssistantInvite.of(
            inviterId = "@assistant-bob:spiral.md",
            isDirect = true,
            ownership = AgentOwnership.SomeoneElses,
            isRechecked = false,
            unconfirmedFor = 30.seconds,
        )
        assertThat(invite).isEqualTo(AssistantInvite.Undetermined)
    }

    private fun ownership(name: String): AgentOwnership = when (name) {
        "own:personal_assistant" -> AgentOwnership.Own(aCard(AgentKind.PersonalAssistant))
        "own:sales" -> AgentOwnership.Own(aCard(AgentKind.Other))
        "someoneElses" -> AgentOwnership.SomeoneElses
        "unknown:reading" -> AgentOwnership.Unknown(isReading = true)
        "unknown:idle" -> AgentOwnership.Unknown(isReading = false)
        else -> error(name)
    }

    private fun aCard(kind: AgentKind) = AgentCard(
        id = AgentId.of("a1"),
        userId = UserId("@assistant-ann:spiral.md"),
        displayName = "Ann",
        avatarUrl = null,
        kind = kind,
        lifecycle = AgentLifecycle.Active,
        isPaused = false,
        isShownInSearch = false,
        roomCount = 0,
        toolCount = 0,
    )
}
