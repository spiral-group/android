/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomdetails.impl.spiral.RoomAction.AgentSettings
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Call
import io.element.android.features.roomdetails.impl.spiral.RoomAction.CallWaiting
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Invite
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Join
import io.element.android.features.roomdetails.impl.spiral.RoomAction.JoinWaiting
import io.element.android.features.roomdetails.impl.spiral.RoomAction.More
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Mute
import io.element.android.features.roomdetails.impl.spiral.RoomAction.MuteWaiting
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Placeholder
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Unmute
import io.element.android.features.roomdetails.impl.spiral.RoomAction.Video
import io.element.android.features.roomdetails.impl.spiral.RoomAction.VideoWaiting
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.history.RoomHistoryVisibility
import org.junit.Test

/** W10 § 7.2's table for the action row, the security facts and the red rows (A16-2 commit 1). */
class RoomDetailsRulesTest {
    private val own = OwnAgentSlot.Own(AgentId.of("pa-1"), UserId("@assistant-me:spiral.md"))
    private val noCall = RoomCallState.Unavailable
    private val canCall = RoomCallState.StandBy(canStartCall = true, isDM = false)
    private val callOn = RoomCallState.OnGoing(canJoinCall = false, isAudioCall = true, isUserInTheCall = false, isUserLocallyInTheCall = false)

    private data class ActionsCase(
        val name: String,
        val isDm: Boolean,
        val ownAgent: OwnAgentSlot,
        val call: RoomCallState,
        val muted: Boolean?,
        val expected: List<RoomAction>,
    )

    @Test
    fun `the action row, by kind of chat, call and sound`() {
        listOf(
            ActionsCase("group, calls unavailable", false, OwnAgentSlot.None, noCall, false, listOf(Mute, Invite, More)),
            ActionsCase("group, mode not read yet: Mute held", false, OwnAgentSlot.None, noCall, null, listOf(MuteWaiting, Invite, More)),
            ActionsCase("group muted, calls possible", false, OwnAgentSlot.None, canCall, true, listOf(Call, Video, Unmute, Invite, More)),
            ActionsCase("group, call on: one Join", false, OwnAgentSlot.None, callOn, false, listOf(Join, Mute, Invite, More)),
            ActionsCase(
                "group, calls not allowed",
                false,
                OwnAgentSlot.None,
                RoomCallState.StandBy(canStartCall = false, isDM = false),
                false,
                listOf(Mute, Invite, More)
            ),
            ActionsCase("person: never Invite (AD64)", true, OwnAgentSlot.None, noCall, false, listOf(Mute, More)),
            ActionsCase("own agent: Settings in Mute's place", true, own, noCall, false, listOf(AgentSettings, More)),
            ActionsCase("own agent, muted: still Settings", true, own, noCall, true, listOf(AgentSettings, More)),
            ActionsCase("agent whose owner is read: a placeholder", true, OwnAgentSlot.Reading, noCall, null, listOf(Placeholder, More)),
            ActionsCase("someone else's agent, or a failed read", true, OwnAgentSlot.None, canCall, false, listOf(Call, Video, Mute, More)),
        ).forEach { case ->
            assertWithMessage(case.name).that(roomActions(case.isDm, case.ownAgent, case.call, case.muted)).isEqualTo(case.expected)
        }
    }

    // ANDROID-PLAN K3: room details reserve the call slots from the first frame, by the same rule as the other slots
    @Test
    fun `a direct chat keeps its call slots while the call state is read, as the room's call says they will be`() {
        val unread = RoomCallState.Unavailable
        assertThat(roomActions(true, OwnAgentSlot.None, unread, false, isCallStateKnown = false, hasRoomCall = false))
            .isEqualTo(listOf(CallWaiting, VideoWaiting, Mute, More))
        assertThat(roomActions(true, OwnAgentSlot.None, unread, false, isCallStateKnown = false, hasRoomCall = true))
            .isEqualTo(listOf(JoinWaiting, Mute, More))
        // Read: the slots the waiting ones stood for, in their place
        assertThat(roomActions(true, OwnAgentSlot.None, canCall, false, isCallStateKnown = true)).isEqualTo(listOf(Call, Video, Mute, More))
        assertThat(roomActions(true, OwnAgentSlot.None, callOn, false, isCallStateKnown = true)).isEqualTo(listOf(Join, Mute, More))
        // A group keeps them too, since its calls (K4)
        assertThat(
            roomActions(false, OwnAgentSlot.None, unread, false, isCallStateKnown = false)
        ).isEqualTo(listOf(CallWaiting, VideoWaiting, Mute, Invite, More))
        assertThat(
            roomActions(false, OwnAgentSlot.None, unread, false, isCallStateKnown = false, hasRoomCall = true)
        ).isEqualTo(listOf(JoinWaiting, Mute, Invite, More))
    }

    // ANDROID-PLAN K3: the page's read of the right to call and the call state's own read land in either order
    @Test
    fun `the call state is whole only once the right to call is read and the call state agrees with it`() {
        val cannotStart = RoomCallState.StandBy(canStartCall = false, isDM = true)
        // Not read yet, or calls not known to be on: the slots hold their places
        assertThat(isCallStateKnown(canCall, canCall = null, isEmptyDm = false)).isFalse()
        assertThat(isCallStateKnown(RoomCallState.Unavailable, canCall = true, isEmptyDm = false)).isFalse()
        // The right is there and so is the other side, but the call state says no call can start: its own read is still on its way
        assertThat(isCallStateKnown(cannotStart, canCall = true, isEmptyDm = false)).isFalse()
        // Agreed: a call can start, a call is on, there is no right (a failed read included), the other side has left
        assertThat(isCallStateKnown(canCall, canCall = true, isEmptyDm = false)).isTrue()
        assertThat(isCallStateKnown(callOn, canCall = false, isEmptyDm = false)).isTrue()
        assertThat(isCallStateKnown(cannotStart, canCall = false, isEmptyDm = false)).isTrue()
        assertThat(isCallStateKnown(cannotStart, canCall = true, isEmptyDm = true)).isTrue()
    }

    // Hardening 5: the call presenter's read failed while the page's had the right
    @Test
    fun `past the wait, the page's own read of the right answers for a call presenter that never agreed, and for nothing else`() {
        val cannotStart = RoomCallState.StandBy(canStartCall = false, isDM = true)
        assertThat(awaitsCallPresenter(cannotStart, canCall = true, isEmptyDm = false)).isTrue()
        assertThat(drawnCallState(cannotStart, canCall = true, isEmptyDm = false, hasWaitedForCallPresenter = false)).isEqualTo(cannotStart)
        assertThat(drawnCallState(cannotStart, canCall = true, isEmptyDm = false, hasWaitedForCallPresenter = true))
            .isEqualTo(RoomCallState.StandBy(canStartCall = true, isDM = true))
        // No right, not read, the other side gone, a call on, calls off: the call state is drawn as it is
        for ((state, right, isEmptyDm) in listOf(
            Triple(cannotStart, false, false),
            Triple(cannotStart, null, false),
            Triple(cannotStart, true, true),
            Triple(callOn, true, false),
            Triple(RoomCallState.Unavailable, true, false),
        )) {
            assertThat(awaitsCallPresenter(state, right, isEmptyDm)).isFalse()
            assertThat(drawnCallState(state, right, isEmptyDm, hasWaitedForCallPresenter = true)).isEqualTo(state)
        }
    }

    @Test
    fun `the row has as many slots whatever the reads say, so it never reflows`() {
        for (isDm in listOf(false, true)) {
            val sizes = listOf(OwnAgentSlot.None, OwnAgentSlot.Reading, own).flatMap { ownAgent ->
                listOf(null, true, false).map { muted -> roomActions(isDm, ownAgent, noCall, muted).size }
            }
            assertWithMessage("isDm=$isDm").that(sizes.toSet()).hasSize(1)
        }
    }

    @Test
    fun `security facts`() {
        val shared = RoomHistoryVisibility.Shared
        assertThat(securityFacts(isEncrypted = true, isPublic = false, isDm = false, history = shared))
            .containsExactly(SecurityFact.Encrypted, SecurityFact.HistoryShared)
            .inOrder()
        assertThat(securityFacts(isEncrypted = false, isPublic = true, isDm = false, history = shared))
            .containsExactly(SecurityFact.NotEncrypted, SecurityFact.Public)
            .inOrder()
        assertThat(securityFacts(isEncrypted = true, isPublic = true, isDm = false, history = RoomHistoryVisibility.WorldReadable))
            .containsExactly(SecurityFact.Encrypted, SecurityFact.Public, SecurityFact.HistoryWorldReadable)
            .inOrder()
        assertThat(securityFacts(isEncrypted = true, isPublic = false, isDm = false, history = RoomHistoryVisibility.Joined))
            .containsExactly(SecurityFact.Encrypted, SecurityFact.HistoryHidden)
            .inOrder()
        // A direct chat has no new members
        assertThat(securityFacts(isEncrypted = true, isPublic = false, isDm = true, history = shared)).containsExactly(SecurityFact.Encrypted)
        // Not known yet: the likelier answer's places, a placeholder of the encrypted row's size and the history fact
        assertThat(securityFacts(isEncrypted = null, isPublic = false, isDm = false, history = shared))
            .containsExactly(SecurityFact.EncryptionWaiting, SecurityFact.HistoryShared)
            .inOrder()
        assertThat(securityFacts(isEncrypted = null, isPublic = false, isDm = true, history = shared)).containsExactly(SecurityFact.EncryptionWaiting)
    }

    @Test
    fun `the red rows`() {
        // A person's chat, read
        assertThat(roomEnd(isDm = true, isDmMemberLoading = false, hasDmMember = true, canReportRoom = true, offersLeave = true, isLeaveReading = false))
            .isEqualTo(RoomEnd(block = EndRow.Shown, report = EndRow.Hidden, leave = EndRow.Shown))
        // Its first frames: Block and Leave hold their places
        assertThat(roomEnd(isDm = true, isDmMemberLoading = true, hasDmMember = false, canReportRoom = null, offersLeave = false, isLeaveReading = false))
            .isEqualTo(RoomEnd(block = EndRow.Waiting, report = EndRow.Hidden, leave = EndRow.Waiting))
        // The own assistant: never Leave (W10 § 7.4)
        assertThat(roomEnd(isDm = true, isDmMemberLoading = false, hasDmMember = true, canReportRoom = true, offersLeave = false, isLeaveReading = false))
            .isEqualTo(RoomEnd(block = EndRow.Shown, report = EndRow.Hidden, leave = EndRow.Hidden))
        // An assistant whose owner is being read: Leave waits, never offered before the answer
        assertThat(roomEnd(isDm = true, isDmMemberLoading = false, hasDmMember = true, canReportRoom = true, offersLeave = false, isLeaveReading = true))
            .isEqualTo(RoomEnd(block = EndRow.Shown, report = EndRow.Hidden, leave = EndRow.Waiting))
        // A group: Report as the server allows, held while it is asked
        assertThat(roomEnd(isDm = false, isDmMemberLoading = false, hasDmMember = false, canReportRoom = null, offersLeave = true, isLeaveReading = false))
            .isEqualTo(RoomEnd(block = EndRow.Hidden, report = EndRow.Waiting, leave = EndRow.Shown))
        assertThat(roomEnd(isDm = false, isDmMemberLoading = false, hasDmMember = false, canReportRoom = false, offersLeave = true, isLeaveReading = false))
            .isEqualTo(RoomEnd(block = EndRow.Hidden, report = EndRow.Hidden, leave = EndRow.Shown))
    }
}
