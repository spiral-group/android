/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.model.anInviteSender
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class ChatRowStateTest {
    @Test
    fun `the other side of a chat with one, and only there`() {
        assertThat(aRow("@bob:server").dmUserId).isEqualTo(UserId("@bob:server"))
        assertThat(aRow("@bob:server", isDm = false).dmUserId).isNull()
        assertThat(aRow().dmUserId).isNull()
        assertThat(aRow("@bob:server", "@carol:server").dmUserId).isNull()
    }

    @Test
    fun `the other side of an invite is who sent it`() {
        val invite = aRoomListRoomSummary(
            displayType = RoomSummaryDisplayType.INVITE,
            isDm = true,
            inviteSender = anInviteSender(userId = UserId("@assistant-bob:server")),
        )
        val row = aChatRowState(invite, isInviteSeen = false, showAllActivity = false)
        assertThat(row.dmUserId).isEqualTo(UserId("@assistant-bob:server"))
        assertThat(row.isAgent).isTrue()
        assertThat(row.unread).isEqualTo(ChatRowUnread.Dot)
    }

    @Test
    fun `online is of the other side`() {
        val online = setOf(UserId("@bob:server"))
        assertThat(aRow("@bob:server", onlinePeople = online).isOnline).isTrue()
        assertThat(aRow("@carol:server", onlinePeople = online).isOnline).isFalse()
        assertThat(aRow("@bob:server", isDm = false, onlinePeople = online).isOnline).isFalse()
    }

    @Test
    fun `an agent is known by its id, on any server`() {
        assertThat(aRow("@agent-x:server").isAgent).isTrue()
        assertThat(aRow("@assistant-x:other").isAgent).isTrue()
        assertThat(aRow("@bob:server").isAgent).isFalse()
        assertThat(aRow("@agent-x:server", isDm = false).isAgent).isFalse()
    }

    @Test
    fun `no assistant's chat offers Leave until its owner is read`() {
        assertThat(aRow("@assistant-x:server").offersLeave).isFalse()
        assertThat(aRow("@assistant-x:other").offersLeave).isFalse()
        assertThat(aRow("@agent-x:server").offersLeave).isTrue()
        assertThat(aRow("@bob:server").offersLeave).isTrue()
        // Joined elsewhere, and so not marked as direct
        assertThat(aRow("@assistant-x:server", isDm = false).offersLeave).isFalse()
        // Marked as direct, with another account of the platform in it
        assertThat(aRow("@assistant-x:server", "@bob:server").offersLeave).isFalse()
        assertThat(aRow("@bob:server", "@assistant-x:server").offersLeave).isFalse()
    }

    @Test
    fun `an assistant's chat offers Leave only once it is known not to be the own assistant's`() {
        val row = aRow("@assistant-x:server")
        assertThat(row.soleAssistant).isEqualTo(UserId("@assistant-x:server"))
        val own = AgentOwnership.Own(anAgentCard(userId = UserId("@assistant-x:server")))
        val ownOther = AgentOwnership.Own(anAgentCard(userId = UserId("@assistant-x:server"), kind = AgentKind.Other))
        assertThat(row.copy(assistantOwnership = own).offersLeave).isFalse()
        assertThat(row.copy(assistantOwnership = AgentOwnership.Unknown(isReading = true)).offersLeave).isFalse()
        // A failed read is never «not mine»
        assertThat(row.copy(assistantOwnership = AgentOwnership.Unknown(isReading = false)).offersLeave).isFalse()
        assertThat(row.copy(assistantOwnership = AgentOwnership.SomeoneElses).offersLeave).isTrue()
        assertThat(row.copy(assistantOwnership = ownOther).offersLeave).isTrue()
        // Its sheet read the other side of a chat with a name of its own
        assertThat(aRow().copy(dmUserId = UserId("@assistant-x:server"), assistantOwnership = AgentOwnership.SomeoneElses).offersLeave).isTrue()
        // Two others: no single owner decides
        assertThat(aRow("@assistant-x:server", "@bob:server").copy(assistantOwnership = AgentOwnership.SomeoneElses).offersLeave).isFalse()
        assertThat(aRow("@assistant-x:server", "@bob:server").soleAssistant).isNull()
    }

    @Test
    fun `a named chat without heroes offers Leave once it is known to be more than a chat with one`() {
        fun named(members: Long) = aRoomListRoomSummary(isDm = false, isDirect = false, heroes = emptyList(), activeMembersCount = members)
            .toChatRowState(isInviteSeen = true, showAllActivity = false, onlinePeople = emptySet(), isCallShown = false)
        assertThat(named(members = 3).offersLeave).isTrue()
        assertThat(named(members = 2).offersLeave).isFalse()
        assertThat(named(members = 2).copy(readOthers = persistentListOf(UserId("@bob:server"))).offersLeave).isTrue()
        val withAssistant = named(members = 2).copy(readOthers = persistentListOf(UserId("@assistant-x:server")))
        assertThat(withAssistant.soleAssistant).isEqualTo(UserId("@assistant-x:server"))
        assertThat(withAssistant.offersLeave).isFalse()
    }

    @Test
    fun `only a direct invite from an assistant's id asks whose it is`() {
        fun invite(sender: String, isDirect: Boolean = true) = aChatRowState(
            aRoomListRoomSummary(displayType = RoomSummaryDisplayType.INVITE, isDirect = isDirect, inviteSender = anInviteSender(userId = UserId(sender))),
        )
        assertThat(invite("@assistant-x:other").assistantInviteCandidate?.inviterId).isEqualTo(UserId("@assistant-x:other"))
        assertThat(invite("@assistant-x:server", isDirect = false).assistantInviteCandidate).isNull()
        assertThat(invite("@agent-x:server").assistantInviteCandidate).isNull()
        assertThat(invite("@bob:server").assistantInviteCandidate).isNull()
        assertThat(invite("@bob:server").offersDecline).isTrue()
    }

    @Test
    fun `a chat with one whose other side isn't known offers no Leave, a group with an assistant does`() {
        assertThat(aRow().offersLeave).isFalse()
        // Its sheet is open, and the room was read
        assertThat(aRow().copy(dmUserId = UserId("@bob:server")).offersLeave).isTrue()
        assertThat(aRow().copy(dmUserId = UserId("@assistant-x:server")).offersLeave).isFalse()
        assertThat(aRow(isDm = false).offersLeave).isTrue()
        assertThat(aRow("@assistant-x:server", "@bob:server", isDm = false).offersLeave).isTrue()
    }

    @Test
    fun `nobody is online in a room that moved`() {
        val online = setOf(UserId("@bob:server"))
        assertThat(aRow("@bob:server", onlinePeople = online, isTombstoned = true).isOnline).isFalse()
    }

    @Test
    fun `a chat is drawn as a person when it is one with one`() {
        assertThat(aRow("@bob:server").summary.avatarType().isPerson).isTrue()
        // Its heroes haven't come
        assertThat(aRow().summary.avatarType().isPerson).isTrue()
        assertThat(aRow("@bob:server", "@carol:server").summary.avatarType().isPerson).isFalse()
        // A room of two that nobody marked as direct
        assertThat(aRow("@bob:server", isDm = false).summary.avatarType().isPerson).isFalse()
        assertThat(aRow("@bob:server", isTombstoned = true).summary.avatarType().isPerson).isFalse()
    }

    @Test
    fun `a person's avatar is theirs, or the room's own picture, and an invite's is of who sent it`() {
        assertThat(aRow("@bob:server").summary.personAvatarData().id).isEqualTo("@bob:server")
        assertThat(aRow().summary.personAvatarData().id).isEqualTo("!roomId:domain")
        val invite = aRoomListRoomSummary(
            displayType = RoomSummaryDisplayType.INVITE,
            isDm = true,
            inviteSender = anInviteSender(userId = UserId("@assistant-bob:server")),
        )
        assertThat(invite.personAvatarData().id).isEqualTo("@assistant-bob:server")
        assertThat(invite.personAvatarData().name).isEqualTo(invite.avatarData.name)
        assertThat(invite.avatarType().isPerson).isTrue()
        val picture = AvatarData(id = "!roomId:domain", name = "Room", url = "url", size = AvatarSize.RoomListItem)
        val withPicture = aRoomListRoomSummary(isDm = true, avatarData = picture, heroes = listOf(picture.copy(id = "@bob:server")))
        assertThat(withPicture.personAvatarData()).isEqualTo(picture)
    }

    @Test
    fun `a muted chat`() {
        assertThat(aRow(mode = RoomNotificationMode.MUTE).isMuted).isTrue()
        assertThat(aRow(mode = RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY).isMuted).isFalse()
        assertThat(aRow(mode = null).isMuted).isFalse()
    }

    private fun aRow(
        vararg heroes: String,
        isDm: Boolean = true,
        mode: RoomNotificationMode? = null,
        onlinePeople: Set<UserId> = emptySet(),
        isTombstoned: Boolean = false,
    ) = aRoomListRoomSummary(
        isTombstoned = isTombstoned,
        isDm = isDm,
        isDirect = isDm,
        notificationMode = mode,
        heroes = heroes.map { AvatarData(id = it, name = null, size = AvatarSize.RoomListItem) },
    ).toChatRowState(isInviteSeen = true, showAllActivity = false, onlinePeople = onlinePeople, isCallShown = false)

    // 1.0.5, as iOS: a line that is the live call leads with its icon, so the trailing badge goes
    @Test
    fun `a call's line shows unless the row says something else, and a live one takes the call badge's place`() {
        fun call(outcome: SpiralCall.Outcome) = SpiralCall(
            outcome = outcome,
            kind = SpiralCall.Kind.Voice,
            direction = SpiralCall.Direction.Incoming,
            isMissed = outcome == SpiralCall.Outcome.Missed,
            ringsUntilMillis = null,
        )

        val live = call(SpiralCall.Outcome.Running(startedMillis = 1_000, isGroup = false, isCallerAlone = false, isOwnInCall = false, canJoin = true))
        val missed = call(SpiralCall.Outcome.Missed)

        val liveRow = aChatRowState(aRoomListRoomSummary(hasRoomCall = true, latestCall = live))
        assertThat(liveRow.callLine).isEqualTo(live)
        assertThat(liveRow.showsCallBadge).isFalse()

        // The room has a call, but its line is about another one
        val missedRow = aChatRowState(aRoomListRoomSummary(hasRoomCall = true, latestCall = missed))
        assertThat(missedRow.callLine).isEqualTo(missed)
        assertThat(missedRow.showsCallBadge).isTrue()

        // A room that moved, or a ring that failed to send, says that instead
        val moved = aChatRowState(aRoomListRoomSummary(hasRoomCall = true, isTombstoned = true, latestCall = live))
        assertThat(moved.callLine).isNull()
        assertThat(moved.showsCallBadge).isTrue()
        assertThat(aChatRowState(aRoomListRoomSummary(latestEvent = LatestEvent.Error, latestCall = missed)).callLine).isNull()

        assertThat(aChatRowState(aRoomListRoomSummary(hasRoomCall = true)).showsCallBadge).isTrue()
        assertThat(aChatRowState(aRoomListRoomSummary()).showsCallBadge).isFalse()
        // Nobody to join in it
        assertThat(aChatRowState(aRoomListRoomSummary(hasRoomCall = true), isCallShown = false).showsCallBadge).isFalse()
    }
}
