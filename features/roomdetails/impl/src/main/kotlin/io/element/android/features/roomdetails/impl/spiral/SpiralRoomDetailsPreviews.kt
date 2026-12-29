/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.RoomTopicState
import io.element.android.features.roomdetails.impl.aDmLoadingRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.features.roomdetails.impl.aRoomNotificationSettings
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.room.history.RoomHistoryVisibility
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant

/**
 * [SpiralRoomDetailsState] as the presenter makes it from Element's [details] and what else is known, by the same rules: previews and
 * tests draw what the app draws.
 */
fun aSpiralRoomDetailsState(
    details: RoomDetailsState = aRoomDetailsState(),
    ownAgent: OwnAgentSlot = OwnAgentSlot.None,
    isEncrypted: Boolean? = details.isEncrypted,
    canReportRoom: Boolean? = details.canReportRoom,
    isLeaveReading: Boolean = false,
    showsBody: Boolean = true,
    showsDebugInfo: Boolean = false,
    agentsCount: Int? = null,
    peopleCount: Long? = details.memberCount,
    presence: Presence? = null,
    hasPresenceLine: Boolean = directChatOther(details) != null,
) = SpiralRoomDetailsState(
    details = details,
    showsBody = showsBody,
    ownAgent = ownAgent,
    isAgentChat = isAgentChat(details),
    actions = roomActions(
        isDm = details.isDm,
        ownAgent = ownAgent,
        callState = details.roomCallState,
        isMuted = details.roomNotificationSettings?.let { it.mode == RoomNotificationMode.MUTE },
    ).toImmutableList(),
    isNotificationModeKnown = details.roomNotificationSettings != null,
    securityFacts = securityFacts(
        isEncrypted = isEncrypted,
        isPublic = details.isPublic,
        isDm = details.isDm,
        history = details.roomHistoryVisibility,
    ).toImmutableList(),
    end = roomEnd(
        isDm = details.isDm,
        isDmMemberLoading = details.isDmMemberLoading,
        hasDmMember = details.dmOtherMemberDetailsState != null,
        canReportRoom = canReportRoom,
        offersLeave = details.offersLeave,
        isLeaveReading = isLeaveReading,
    ),
    showsDebugInfo = showsDebugInfo,
    agentsCount = agentsCount.takeUnless { details.isDm },
    peopleCount = peopleCount.takeUnless { details.isDm },
    presence = presence,
    hasPresenceLine = hasPresenceLine,
)

private val anAssistant = UserId("@assistant-olena:spiral.md")
private val anAgent = UserId("@agent-scout:spiral.md")

/** A one-to-one chat with an agent, its member read. */
private fun anAgentDmState(userId: UserId, name: String) = aDmLoadingRoomDetailsState().copy(
    roomName = name,
    heroes = listOf(MatrixUser(userId, displayName = name)).toImmutableList(),
    roomType = RoomDetailsType.Dm(aDmRoomMember(userId = userId, displayName = name)),
    isDmMemberLoading = false,
    roomTopic = RoomTopicState.Hidden,
    roomNotificationSettings = aRoomNotificationSettings(mode = RoomNotificationMode.ALL_MESSAGES, isDefault = true),
)

/** A topic longer than its three lines, without the `|` of Element's sample, which the accessibility check's exceptions can't name. */
private val aLongTopic = RoomTopicState.ExistingTopic(
    "Welcome to the marketing team's room. The wiki is at https://domain.org/wiki/Marketing, and anything from the launch week to " +
        "the press list and the support inbox is talked about here."
)

private fun SpiralRoomDetailsState.withLongTopic() =
    if (details.roomTopic is RoomTopicState.ExistingTopic) copy(details = details.copy(roomTopic = aLongTopic)) else this

internal class SpiralRoomDetailsStatePreviewParam : PreviewParameterProvider<SpiralRoomDetailsState> {
    override val values: Sequence<SpiralRoomDetailsState>
        get() = sequenceOf(
            // 0 A group, as a member who may invite and edit
            aSpiralRoomDetailsState(
                aRoomDetailsState(
                    canInvite = true,
                    canEdit = true,
                    isPublic = false,
                    displayAdminSettings = true,
                    pinnedMessagesCount = 2,
                    roomNotificationSettings = aRoomNotificationSettings(mode = RoomNotificationMode.ALL_MESSAGES, isDefault = true),
                ),
                agentsCount = 2,
            ),
            // 1 A public group, not encrypted, as a member without rights, muted
            aSpiralRoomDetailsState(
                aRoomDetailsState(
                    isEncrypted = false,
                    isPublic = true,
                    canInvite = false,
                    canShowSecurityAndPrivacy = false,
                    roomTopic = RoomTopicState.Hidden,
                    pinnedMessagesCount = 0,
                )
            ),
            // 2 A one-to-one chat with a person
            aSpiralRoomDetailsState(aDmRoomDetailsState().copy(canShowSecurityAndPrivacy = false, canEdit = false, pinnedMessagesCount = 0)),
            // 3 The same chat in its first frames: the member and the notification mode are still being read
            aSpiralRoomDetailsState(aDmLoadingRoomDetailsState().copy(roomNotificationSettings = null, roomTopic = RoomTopicState.Hidden)),
            // 4 The person's own assistant
            aSpiralRoomDetailsState(
                anAgentDmState(anAssistant, "Olena's assistant").copy(offersLeave = false),
                ownAgent = OwnAgentSlot.Own(AgentId.of("pa-1"), anAssistant),
            ),
            // 5 An assistant whose owner is still being read
            aSpiralRoomDetailsState(
                anAgentDmState(anAssistant, "Olena's assistant").copy(offersLeave = false),
                ownAgent = OwnAgentSlot.Reading,
                isLeaveReading = true,
            ),
            // 6 Someone else's agent
            aSpiralRoomDetailsState(anAgentDmState(anAgent, "Scout")),
            // 7 A group with a call on, which the person may join
            aSpiralRoomDetailsState(
                aRoomDetailsState(
                    roomCallState = RoomCallState.OnGoing(canJoinCall = true, isAudioCall = false, isUserInTheCall = false, isUserLocallyInTheCall = false),
                    canInvite = true,
                    roomNotificationSettings = aRoomNotificationSettings(mode = RoomNotificationMode.ALL_MESSAGES, isDefault = true),
                ),
                agentsCount = 1,
            ),
            // 8 A slow first read: the rows still waiting hold their places, the members not read yet People's number and the header's line
            aSpiralRoomDetailsState(
                aRoomDetailsState().copy(roomNotificationSettings = null),
                isEncrypted = null,
                canReportRoom = null,
                peopleCount = null,
            ),
            // 9 Before the rights are read: the hero and the actions only
            aSpiralRoomDetailsState(aRoomDetailsState(), showsBody = false),
            // 10 A long name, no topic, history hidden, a call possible
            aSpiralRoomDetailsState(
                aRoomDetailsState(
                    roomName = "The quarterly planning group for the whole of the northern region",
                    roomAlias = null,
                    roomTopic = RoomTopicState.CanAddTopic,
                    isPublic = false,
                    roomHistoryVisibility = RoomHistoryVisibility.Joined,
                    roomCallState = aStandByCallState(canStartCall = true),
                    canInvite = true,
                )
            ),
            // 11 A one-to-one chat with a person who has a status (1.0.4)
            aSpiralRoomDetailsState(
                aDmRoomDetailsState().copy(
                    roomType = RoomDetailsType.Dm(
                        aDmRoomMember(displayedStatus = DisplayedStatus.UserSet(UserStatus(emoji = "🌴", text = "On holiday until Monday"))),
                    ),
                    canShowSecurityAndPrivacy = false,
                    canEdit = false,
                    pinnedMessagesCount = 0,
                )
            ),
        ).map { it.withLongTopic() }
}

@PreviewsDayNight
@Composable
internal fun SpiralRoomDetailsViewPreview(@PreviewParameter(SpiralRoomDetailsStatePreviewParam::class) state: SpiralRoomDetailsState) = ElementPreview {
    ContentToPreview(state)
}

/** A one-to-one chat whose other member is still being read: its final layout, before it fills in (A17-3; Spiral's view since A16-2). */
@PreviewsDayNight
@Composable
internal fun SpiralRoomDetailsDmLoadingPreview() = ElementPreview {
    ContentToPreview(aSpiralRoomDetailsState(aDmLoadingRoomDetailsState()).withLongTopic())
}

/** A direct chat's hero with its presence (W10 § 7.1, § 7.5): a person online, an own assistant paused, someone else's agent online. */
@PreviewsDayNight
@Composable
internal fun RoomDetailsHeroPresencePreview(
    @PreviewParameter(SpiralRoomDetailsStateHeroPresencePreviewParam::class) state: SpiralRoomDetailsState,
) = ElementPreview {
    ContentToPreview(state)
}

internal class SpiralRoomDetailsStateHeroPresencePreviewParam : PreviewParameterProvider<SpiralRoomDetailsState> {
    private fun online(isAgent: Boolean = false) =
        Presence(
            Presence.State.Online,
            lastActiveAgoMillis = 1_000,
            currentlyActive = true,
            lastSeenBucket = null,
            receivedAt = Instant.now(),
            isAgent = isAgent,
        )

    override val values: Sequence<SpiralRoomDetailsState>
        get() = sequenceOf(
            aSpiralRoomDetailsState(
                aDmRoomDetailsState().copy(
                    roomTopic = RoomTopicState.Hidden,
                    canShowSecurityAndPrivacy = false,
                    canEdit = false,
                    pinnedMessagesCount = 0,
                ),
                presence = online().copy(state = Presence.State.Offline, currentlyActive = false, lastActiveAgoMillis = 5 * 60_000L),
            ),
            aSpiralRoomDetailsState(
                anAgentDmState(anAssistant, "Olena's assistant").copy(offersLeave = false),
                ownAgent = OwnAgentSlot.Own(AgentId.of("pa-1"), anAssistant),
                presence = online(isAgent = true).copy(isAgentPaused = true),
            ),
            aSpiralRoomDetailsState(anAgentDmState(anAgent, "Scout"), presence = online(isAgent = true)),
            // Not known yet: a blank line holds the place, so the actions stay where they will be
            aSpiralRoomDetailsState(
                aDmRoomDetailsState().copy(
                    roomTopic = RoomTopicState.Hidden,
                    canShowSecurityAndPrivacy = false,
                    canEdit = false,
                    pinnedMessagesCount = 0,
                ),
                presence = null,
            ),
        )
}

@Composable
private fun ContentToPreview(state: SpiralRoomDetailsState) {
    SpiralRoomDetailsView(
        state = state,
        goBack = {},
        onActionClick = {},
        // As the node does: a one-to-one chat shares only once its person is known
        onShareRoom = { }.takeUnless { state.details.isDmMemberLoading },
        openRoomMemberList = {},
        openRoomNotificationSettings = {},
        invitePeople = {},
        openAvatarPreview = { _, _ -> },
        openPollHistory = {},
        openMediaGallery = {},
        openAdminSettings = {},
        onJoinCallClick = {},
        onPinnedMessagesClick = {},
        onThreadsClick = {},
        onSecurityAndPrivacyClick = {},
        onProfileClick = {},
        onReportRoomClick = {},
        onOwnAgentClick = { _, _ -> },
        onAgentsClick = {},
        leaveRoomView = {},
    )
}
