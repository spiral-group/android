/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomcall.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CurrentCall
import io.element.android.features.call.api.CurrentCallService
import io.element.android.features.call.test.FakeCurrentCallService
import io.element.android.features.enterprise.test.FakeSessionEnterpriseService
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.room.CallIntentConsensus
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.StateEventType
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRules
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RoomCallStatePresenterTest {
    @Test
    fun `present - initial state`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(false),
            )
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            val initialState = awaitItem()
            assertThat(initialState).isEqualTo(
                RoomCallState.StandBy(
                    canStartCall = false,
                    isDM = true // AGENT-PLATFORM
                )
            )
        }
    }

    @Test
    fun `present - a DM with no other member cannot start a call`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true, activeMembersCount = 1, joinedMembersCount = 1),
                roomPermissions = roomPermissions(true),
            )
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.StandBy(
                    canStartCall = false,
                    isDM = true
                )
            )
        }
    }

    @Test
    fun `present - a DM becomes callable once the other member is active`() = runTest {
        val baseRoom = FakeBaseRoom(
            initialRoomInfo = aRoomInfo(isDm = true, activeMembersCount = 1, joinedMembersCount = 1),
            roomPermissions = roomPermissions(true),
        )
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val presenter = createRoomCallStatePresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = false, isDM = true))
            baseRoom.givenRoomInfo(aRoomInfo(isDm = true, activeMembersCount = 2, joinedMembersCount = 2))
            assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = true, isDM = true))
        }
    }

    @Test
    fun `present - a DM whose other member is only invited cannot be called`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true, activeMembersCount = 2, joinedMembersCount = 1),
                roomPermissions = roomPermissions(true),
            )
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = false, isDM = true))
        }
    }

    @Test
    fun `present - element call not available`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(false),
            )
        )
        val presenter = createRoomCallStatePresenter(
            joinedRoom = room,
            isElementCallAvailable = false,
        )
        presenter.test {
            val initialState = awaitItem()
            assertThat(initialState).isEqualTo(
                RoomCallState.Unavailable
            )
        }
    }

    @Test
    fun `present - initial state - user can join call`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true, joinedMembersCount = 2), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            )
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            val initialState = awaitItem()
            assertThat(initialState).isEqualTo(
                RoomCallState.StandBy(
                    canStartCall = true,
                    isDM = true // AGENT-PLATFORM
                )
            )
        }
    }

    @Test
    fun `present - initial state - when is DM room`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true, joinedMembersCount = 2),
                roomPermissions = roomPermissions(true),
            )
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room)
        presenter.test {
            skipItems(1)
            val initialState = awaitItem()
            assertThat(initialState).isEqualTo(
                RoomCallState.StandBy(
                    canStartCall = true,
                    isDM = true
                )
            )
        }
    }

    @Test
    fun `present - call is disabled if user cannot join it even if there is an ongoing call`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomPermissions = roomPermissions(false),
                initialRoomInfo = aRoomInfo(isDm = true, hasRoomCall = true), // AGENT-PLATFORM
            )
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room, startRings = { _, _, _ -> false }) // AGENT-PLATFORM
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = false,
                    isAudioCall = false,
                    isUserInTheCall = false,
                    isUserLocallyInTheCall = false,
                )
            )
        }
    }

    @Test
    fun `present - user has joined the call on another session`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            ).apply {
                givenRoomInfo(
                    aRoomInfo(
                        isDm = true, // AGENT-PLATFORM
                        hasRoomCall = true,
                        activeRoomCallParticipants = listOf(sessionId, A_USER_ID_2), // AGENT-PLATFORM: with somebody to join
                    )
                )
            }
        )
        val presenter = createRoomCallStatePresenter(joinedRoom = room, startRings = { _, _, _ -> false }) // AGENT-PLATFORM
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = false,
                    isUserInTheCall = true,
                    isUserLocallyInTheCall = false,
                )
            )
        }
    }

    @Test
    fun `present - user has joined the call locally`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            ).apply {
                givenRoomInfo(
                    aRoomInfo(
                        isDm = true, // AGENT-PLATFORM
                        hasRoomCall = true,
                        activeRoomCallParticipants = listOf(sessionId),
                    )
                )
            }
        )
        val presenter = createRoomCallStatePresenter(
            joinedRoom = room,
            currentCallService = FakeCurrentCallService(MutableStateFlow(CurrentCall.RoomCall(room.roomId))),
        )
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = false,
                    isUserInTheCall = true,
                    isUserLocallyInTheCall = true,
                )
            )
        }
    }

    @Test
    fun `present - active call with audio Intent`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            ).apply {
                givenRoomInfo(
                    aRoomInfo(
                        isDm = true, // AGENT-PLATFORM
                        hasRoomCall = true,
                        activeCallIntentConsensus = CallIntentConsensus.Full(CallIntent.AUDIO),
                        activeRoomCallParticipants = emptyList(),
                    )
                )
            }
        )
        val presenter = createRoomCallStatePresenter(
            joinedRoom = room,
            currentCallService = FakeCurrentCallService(MutableStateFlow(CurrentCall.RoomCall(room.roomId))),
        )
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = true,
                    isUserInTheCall = false,
                    isUserLocallyInTheCall = true,
                )
            )
        }
    }

    @Test
    fun `present - active call with partial audio Intent`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            ).apply {
                givenRoomInfo(
                    aRoomInfo(
                        isDm = true, // AGENT-PLATFORM
                        hasRoomCall = true,
                        activeCallIntentConsensus = CallIntentConsensus.Partial(CallIntent.AUDIO, 1, 4),
                    )
                )
            }
        )
        val presenter = createRoomCallStatePresenter(
            joinedRoom = room,
            currentCallService = FakeCurrentCallService(MutableStateFlow(CurrentCall.RoomCall(room.roomId))),
        )
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = true,
                    isUserInTheCall = false,
                    isUserLocallyInTheCall = true,
                )
            )
        }
    }

    @Test
    fun `present - active call with no intent defaults to Audio`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            ).apply {
                givenRoomInfo(
                    aRoomInfo(
                        isDm = true, // AGENT-PLATFORM
                        hasRoomCall = true,
                        activeCallIntentConsensus = CallIntentConsensus.None,
                    )
                )
            }
        )
        val presenter = createRoomCallStatePresenter(
            joinedRoom = room,
            currentCallService = FakeCurrentCallService(MutableStateFlow(CurrentCall.RoomCall(room.roomId))),
        )
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = false,
                    isUserInTheCall = false,
                    isUserLocallyInTheCall = true,
                )
            )
        }
    }

    @Test
    fun `present - user leaves the call`() = runTest {
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(isDm = true, joinedMembersCount = 2), // AGENT-PLATFORM
                roomPermissions = roomPermissions(true),
            ).apply {
                givenRoomInfo(
                    aRoomInfo(
                        isDm = true, // AGENT-PLATFORM
                        hasRoomCall = true,
                        activeRoomCallParticipants = listOf(sessionId),
                    )
                )
            }
        )
        val currentCall = MutableStateFlow<CurrentCall>(CurrentCall.RoomCall(room.roomId))
        val currentCallService = FakeCurrentCallService(currentCall = currentCall)
        val presenter = createRoomCallStatePresenter(
            joinedRoom = room,
            currentCallService = currentCallService,
            startRings = { _, _, _ -> false }, // AGENT-PLATFORM
        )
        presenter.test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = false,
                    isUserInTheCall = true,
                    isUserLocallyInTheCall = true,
                )
            )
            // AGENT-PLATFORM: a call this device holds behind another is its own too (W7 § 8.4)
            currentCall.value = CurrentCall.RoomCall(RoomId("!other:server.org"), heldRoomId = room.roomId)
            expectNoEvents()
            currentCall.value = CurrentCall.None
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = false,
                    isUserInTheCall = true,
                    isUserLocallyInTheCall = false,
                )
            )
            room.givenRoomInfo(
                aRoomInfo(
                    isDm = true, // AGENT-PLATFORM
                    hasRoomCall = true,
                    activeRoomCallParticipants = emptyList(),
                )
            )
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(
                    canJoinCall = true,
                    isAudioCall = false,
                    isUserInTheCall = false,
                    isUserLocallyInTheCall = false,
                )
            )
            room.givenRoomInfo(
                aRoomInfo(
                    isDm = true, // AGENT-PLATFORM
                    joinedMembersCount = 2,
                    hasRoomCall = false,
                    activeRoomCallParticipants = emptyList(),
                )
            )
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.StandBy(
                    canStartCall = true,
                    isDM = true // AGENT-PLATFORM
                )
            )
        }
    }

    // AGENT-PLATFORM: Spiral's group calls (K4): a group starts a call and joins the one running
    @Test
    fun `present - a group can start a call, and join its running one`() = runTest {
        val baseRoom = FakeBaseRoom(
            initialRoomInfo = aRoomInfo(isDm = false, hasRoomCall = false, joinedMembersCount = 4),
            roomPermissions = roomPermissions(canJoinCall = true),
        )
        createRoomCallStatePresenter(joinedRoom = FakeJoinedRoom(baseRoom = baseRoom), startRings = { _, _, _ -> false }).test {
            // Each state is awaited exactly: a drain that stops after a quiet real millisecond
            // returned the first state, Unavailable, whenever the machine was busy.
            assertThat(awaitItem()).isEqualTo(RoomCallState.Unavailable)
            assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = true, isDM = false))
            baseRoom.givenRoomInfo(aRoomInfo(isDm = false, hasRoomCall = true, joinedMembersCount = 4))
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(canJoinCall = true, isUserInTheCall = false, isUserLocallyInTheCall = false, isAudioCall = false)
            )
            expectNoEvents()
        }
    }

    // AGENT-PLATFORM: D12 (operator 2026-12-22, «Подзвонити завжди»): with nobody to join, a tap rings, so the state is that of a room
    // without a call: Call, not Join. Rust says when, from the call's members as the room's info has them, unfiltered.
    @Test
    fun `present - a call a start would ring over reads as no call to join, and Join comes with the person who joins it`() = runTest {
        val assistant = UserId("@assistant-alice:example.org")
        val baseRoom = FakeBaseRoom(roomPermissions = roomPermissions(true)).apply {
            givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, hasRoomCall = true, activeRoomCallParticipants = listOf(sessionId, assistant)))
        }
        val asked = mutableListOf<Triple<Boolean, List<UserId>?, UserId>>()
        createRoomCallStatePresenter(
            joinedRoom = FakeJoinedRoom(baseRoom = baseRoom),
            startRings = { isAnswer, participants, ownUserId ->
                asked += Triple(isAnswer, participants, ownUserId)
                participants?.contains(A_USER_ID_2) != true
            },
        ).test {
            assertThat(awaitItem()).isEqualTo(RoomCallState.Unavailable)
            // The first state with calls on: never Join first and Call a moment later
            assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = true, isDM = true))
            assertThat(asked.distinct()).containsExactly(Triple(false, listOf(baseRoom.sessionId, assistant), baseRoom.sessionId))
            baseRoom.givenRoomInfo(
                aRoomInfo(isDm = true, joinedMembersCount = 2, hasRoomCall = true, activeRoomCallParticipants = listOf(assistant, A_USER_ID_2))
            )
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(canJoinCall = true, isUserInTheCall = false, isUserLocallyInTheCall = false, isAudioCall = false)
            )
        }
    }

    // AGENT-PLATFORM: D12: this device's own call that still rings is the call it is in, though Rust would ring again; hung up, it's Call
    @Test
    fun `present - this device's own call nobody has joined yet stays its call until it is over`() = runTest {
        val room = FakeJoinedRoom(baseRoom = FakeBaseRoom(roomPermissions = roomPermissions(true))).apply {
            givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, hasRoomCall = true, activeRoomCallParticipants = listOf(sessionId)))
        }
        val currentCall = MutableStateFlow<CurrentCall>(CurrentCall.RoomCall(room.roomId))
        createRoomCallStatePresenter(
            joinedRoom = room,
            currentCallService = FakeCurrentCallService(currentCall = currentCall),
            startRings = { _, _, _ -> true },
        ).test {
            skipItems(1)
            assertThat(awaitItem()).isEqualTo(
                RoomCallState.OnGoing(canJoinCall = true, isUserInTheCall = true, isUserLocallyInTheCall = true, isAudioCall = false)
            )
            currentCall.value = CurrentCall.None
            assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = true, isDM = true))
        }
    }

    // AGENT-PLATFORM: P2 (operator 2026-12-12; coordinator: «1:1» is the SDK's is_dm flag, no app-side agent check).
    // The same direct room with the person's own assistant, once with the SDK's DM flag up and once down: the call
    // state follows the flag and nothing else, whoever the other member is. What the SDK says about that DM is not
    // pinned here.
    @Test
    fun `present - only the SDK's DM flag makes a chat 1-1, whoever the other member is`() = runTest {
        val assistant = MatrixUser(UserId("@assistant-alice:example.org"), displayName = "Alice's assistant")
        listOf(true, false).forEach { sdkSaysDm ->
            val room = FakeJoinedRoom(
                baseRoom = FakeBaseRoom(
                    initialRoomInfo = aRoomInfo(
                        isDirect = true,
                        isDm = sdkSaysDm,
                        heroes = listOf(assistant),
                        activeMembersCount = 2,
                        joinedMembersCount = 2,
                    ),
                    roomPermissions = roomPermissions(true),
                )
            )
            // AGENT-PLATFORM
            createRoomCallStatePresenter(joinedRoom = room).test {
                skipItems(1)
                assertThat(awaitItem()).isEqualTo(RoomCallState.StandBy(canStartCall = true, isDM = sdkSaysDm))
            }
        }
    }

    // Only the event types used by the test are expected, any other type is an error
    @Suppress("ElseCaseInsteadOfExhaustiveWhen")
    private fun roomPermissions(canJoinCall: Boolean): FakeRoomPermissions {
        return FakeRoomPermissions(
            canSendState = { stateEvent ->
                when (stateEvent) {
                    StateEventType.CallMember -> canJoinCall
                    else -> lambdaError()
                }
            }
        )
    }

    private fun createRoomCallStatePresenter(
        joinedRoom: JoinedRoom,
        currentCallService: CurrentCallService = FakeCurrentCallService(),
        isElementCallAvailable: Boolean = true,
        // AGENT-PLATFORM: Rust's answer to whether a start rings; not asked without a call, nor in one this device is in
        startRings: (isAnswer: Boolean, participants: List<UserId>?, ownUserId: UserId) -> Boolean = { _, _, _ -> lambdaError() },
    ): RoomCallStatePresenter {
        return RoomCallStatePresenter(
            room = joinedRoom,
            currentCallService = currentCallService,
            sessionEnterpriseService = FakeSessionEnterpriseService(
                isElementCallAvailableResult = { isElementCallAvailable },
            ),
            callRules = FakeSpiralCallRules(startRingsLambda = startRings), // AGENT-PLATFORM
        )
    }
}
