/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.shared.spiral

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.userprofile.api.UserProfileState
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.features.userprofile.api.spiral.AgentBlockRow
import io.element.android.features.userprofile.api.spiral.EraseMemoryState
import io.element.android.features.userprofile.api.spiral.SpiralAgentProfile
import io.element.android.features.userprofile.api.spiral.SpiralProfileEvent
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant

/** A16-3's previews: a person in each of their states, an agent in each column of W10 § 7.4, the own profile. */
class SpiralProfileStatePreviewParam : PreviewParameterProvider<SpiralProfileState> {
    private val assistant = UserId("@assistant-ann:spiral.md")
    private val agent = UserId("@agent-shop:spiral.md")

    override val values: Sequence<SpiralProfileState>
        get() = sequenceOf(
            aSpiralProfileState(),
            aSpiralProfileState(profile = aUserProfileState(isBlocked = AsyncData.Success(true))),
            aSpiralProfileState(
                agentBlocks = persistentListOf(AgentBlockRow("a1", "Shop", isUnblocking = false), AgentBlockRow("a2", "Front desk", isUnblocking = true)),
            ),
            aSpiralProfileState(profile = aUserProfileState(verificationState = UserProfileVerificationState.VERIFICATION_VIOLATION)),
            aSpiralProfileState(profile = aUserProfileState(userName = null), isLoading = true, areRowsLoading = true),
            // The profile couldn't be read: the id and the monogram
            aSpiralProfileState(profile = aUserProfileState(userName = null)),
            anAgent(assistant, isOwn = true, offersVerify = false, offersBlock = false, memory = EraseMemoryState.Hidden),
            anAgent(agent, isOwn = true, offersVerify = false, offersBlock = false, memory = EraseMemoryState.Hidden),
            anAgent(agent, isOwn = false, offersVerify = true, offersBlock = true, memory = EraseMemoryState.Offered),
            anAgent(
                assistant,
                isOwn = false,
                isReading = true,
                offersVerify = false,
                offersBlock = null,
                memory = EraseMemoryState.Hidden,
                areRowsLoading = true
            ),
            // Whose it is couldn't be read: Verify, no Block (the operator, 2026-11-26)
            anAgent(agent, isOwn = false, offersVerify = true, offersBlock = false, memory = EraseMemoryState.Hidden),
            aSpiralProfileState(profile = aUserProfileState(isCurrentUser = true), memory = EraseMemoryState.Hidden),
            aSpiralProfileState(memory = EraseMemoryState.Confirming),
            aSpiralProfileState(unblockAsked = AgentBlockRow("a1", "Shop", isUnblocking = false)),
            // A person with a chat to call in: all four actions, «Зателефонувати» the widest of them
            aSpiralProfileState(profile = aUserProfileState(canCall = true, dmRoomId = RoomId("!dm:spiral.md"))),
            // A person with a status long enough to wrap at large type (1.0.4): the emoji leads the first line
            aSpiralProfileState(
                profile = aUserProfileState(displayedStatus = DisplayedStatus.UserSet(UserStatus(emoji = "🌴", text = "Hiking in the Carpathians"))),
            ),
        )

    private fun anAgent(
        userId: UserId,
        isOwn: Boolean,
        offersVerify: Boolean,
        offersBlock: Boolean?,
        memory: EraseMemoryState,
        isReading: Boolean = false,
        areRowsLoading: Boolean = false,
    ) = aSpiralProfileState(
        profile = aUserProfileState(userId = userId, userName = if (userId == assistant) "Ann's assistant" else "Shop").copy(offersBlock = offersBlock),
        agent = SpiralAgentProfile(isAssistant = userId == assistant, isReadingOwnership = isReading, isOwn = isOwn, offersVerify = offersVerify),
        memory = memory,
        areRowsLoading = areRowsLoading,
    )
}

fun aSpiralProfileState(
    profile: UserProfileState = aUserProfileState(),
    isLoading: Boolean = false,
    agent: SpiralAgentProfile? = null,
    memory: EraseMemoryState = EraseMemoryState.Offered,
    agentBlocks: List<AgentBlockRow> = emptyList(),
    unblockAsked: AgentBlockRow? = null,
    areRowsLoading: Boolean = false,
    presence: Presence? = null,
    eventSink: (SpiralProfileEvent) -> Unit = {},
) = SpiralProfileState(
    profile = profile,
    isLoading = isLoading,
    agent = agent,
    memory = memory,
    agentBlocks = agentBlocks.toImmutableList(),
    areRowsLoading = areRowsLoading,
    unblockAsked = unblockAsked,
    presence = presence,
    eventSink = eventSink,
)

/** A profile's presence line (W10 § 7.5). */
class SpiralProfileStatePresencePreviewParam : PreviewParameterProvider<SpiralProfileState> {
    private val assistant = UserId("@assistant-ann:spiral.md")

    private fun online(isAgent: Boolean = false) =
        Presence(
            Presence.State.Online,
            lastActiveAgoMillis = 1_000,
            currentlyActive = true,
            lastSeenBucket = null,
            receivedAt = Instant.now(),
            isAgent = isAgent
        )

    override val values: Sequence<SpiralProfileState>
        get() = sequenceOf(
            aSpiralProfileState(presence = online()),
            aSpiralProfileState(
                presence = online().copy(state = Presence.State.Offline, currentlyActive = false, lastSeenBucket = Presence.LastSeenBucket.Recently)
            ),
            aSpiralProfileState(
                profile = aUserProfileState(userId = assistant, userName = "Ann's assistant").copy(offersBlock = false),
                agent = SpiralAgentProfile(isAssistant = true, isReadingOwnership = false, isOwn = true, offersVerify = false),
                memory = EraseMemoryState.Hidden,
                presence = online(isAgent = true).copy(isAgentPaused = true),
            ),
            // Not known yet: a blank line holds the place, so the actions stay where they will be
            aSpiralProfileState(presence = null),
        )
}
