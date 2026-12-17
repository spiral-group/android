/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRtcSession
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Opening a call's session on its room (check of a fix): a room taken is given back on every way out. */
private const val ASSISTANT = "@assistant-me:server.org"

/** Bob, who may write the hint, names an agent that never joined: the SDK counts it active. */
private val MADE_UP_HINT = SpiralMemberHint(serviceMembers = listOf("@assistant-madeup:server.org"), activeServiceMembersCount = 1)

class MatrixCallSessionsTest {
    @Test
    fun `a session that throws while it is made gives its room back`() = runTest {
        val room = FakeBaseRoom(spiral = FakeSpiralRoom(createRtcSessionResult = { throw AN_EXCEPTION }))
        val opened = runCatchingExceptions {
            sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
        }
        assertThat(opened.isFailure).isTrue()
        room.assertDestroyed()
    }

    @Test
    fun `an open cut off while its session is made (the registry's bound) gives its room back`() = runTest {
        val room = FakeBaseRoom(spiral = FakeSpiralRoom(createRtcSessionResult = { error("never reached") }))
        val opening = launch { sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope) }
        runCurrent()
        opening.cancel()
        runCurrent()
        room.assertDestroyed()
    }

    @Test
    fun `a call reads the room's member hint and its members, and leaves the joined hinted agents out`() = runTest {
        val opened = open(
            // A renamed chat with my assistant: no heroes to say who it is with
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID), aRoomMember(UserId(ASSISTANT))),
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        opened.discard()
    }

    @Test
    fun `a made-up agent in the hint doesn't make a chat with a person the assistant's`() = runTest {
        // Bob, who may write the hint, names an agent that never joined: the SDK counts it active (no member event)
        val opened = open(
            info = aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(A_USER_ID_2))),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf("@assistant-madeup:server.org"), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2)),
        )
        assertThat(opened.scope).isEqualTo(CallScope.DIRECT)
        opened.discard()
    }

    @Test
    fun `made-up agents in the hint don't make a big private group ring`() = runTest {
        val people = (1..9).map { aRoomMember(UserId("@person$it:server.org")) }
        val opened = open(
            info = aRoomInfo(isPublic = false, joinedMembersCount = 10),
            hint = Result.success(
                SpiralMemberHint(serviceMembers = listOf(ASSISTANT, "@agent-madeup-1:server.org", "@agent-madeup-2:server.org"), activeServiceMembersCount = 3)
            ),
            members = people + aRoomMember(UserId(ASSISTANT)),
        )
        // Ten joined, one of them the hinted assistant: nine is over the ring limit
        assertThat(opened.session.config.freshCall).isEqualTo(FreshCall.NOTIFICATION)
        opened.discard()
    }

    @Test
    fun `a group of eight people and their hinted agent rings`() = runTest {
        val people = (1..8).map { aRoomMember(UserId("@person$it:server.org")) }
        val opened = open(
            info = aRoomInfo(isPublic = false, joinedMembersCount = 9),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = people + aRoomMember(UserId(ASSISTANT)),
        )
        assertThat(opened.session.config.freshCall).isEqualTo(FreshCall.RING)
        opened.discard()
    }

    @Test
    fun `members that don't hold every joined one are no answer, the SDK's count, held to the hinted agents`() = runTest {
        val opened = open(
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID)),
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        opened.discard()
    }

    @Test
    fun `members that can't be read are no answer, the SDK's count, held to the hinted agents`() = runTest {
        val opened = open(
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = null,
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        opened.discard()
    }

    @Test
    fun `a member hint that can't be read leaves nobody out, as before the hint, fewer rings, never a failed call`() = runTest {
        val dm = open(
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.failure(AN_EXCEPTION),
            members = null,
        )
        assertThat(dm.scope).isEqualTo(CallScope.DIRECT)
        dm.discard()
        val group = open(info = aRoomInfo(isPublic = false, joinedMembersCount = 9), hint = Result.failure(AN_EXCEPTION), members = null)
        assertThat(group.session.config.freshCall).isEqualTo(FreshCall.NOTIFICATION)
        group.discard()
    }

    @Test
    fun `a members read that never ends opens the call after 5 s, from the stored members it already published`() = runTest {
        val stored = persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2))
        val fake = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) },
                memberHintResult = { Result.success(MADE_UP_HINT) },
            ),
        ).apply { givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(A_USER_ID_2)))) }
        // The stored members come at once, the server's never
        val room = object : BaseRoom by fake {
            override suspend fun updateMembers() {
                fake.givenRoomMembersState(RoomMembersState.Pending(stored))
                awaitCancellation()
            }
        }
        val opening = async { sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope) }
        advanceTimeBy(4_999)
        assertThat(opening.isCompleted).isFalse()
        advanceTimeBy(2)
        val opened = checkNotNull(opening.await())
        assertThat(opened.scope).isEqualTo(CallScope.DIRECT)
        opened.discard()
    }

    @Test
    fun `a members read that failed with every joined member stored uses them, not the SDK's count`() = runTest {
        lateinit var room: FakeBaseRoom
        room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) },
                memberHintResult = { Result.success(MADE_UP_HINT) },
            ),
            updateMembersResult = {
                room.givenRoomMembersState(RoomMembersState.Error(AN_EXCEPTION, persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2))))
            },
        ).apply { givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(A_USER_ID_2)))) }
        val opened = checkNotNull(sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope))
        assertThat(opened.scope).isEqualTo(CallScope.DIRECT)
        opened.discard()
    }

    /** Opens a call on a room of [info] whose hint reads [hint] and whose members load as [members] (null: the read fails). */
    private suspend fun TestScope.open(info: RoomInfo, hint: Result<SpiralMemberHint>, members: List<RoomMember>?): OpenedCall {
        lateinit var room: FakeBaseRoom
        room = FakeBaseRoom(
            spiral = FakeSpiralRoom(createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) }, memberHintResult = { hint }),
            updateMembersResult = {
                room.givenRoomMembersState(
                    if (members == null) RoomMembersState.Error(AN_EXCEPTION) else RoomMembersState.Ready(members.toImmutableList())
                )
            },
        ).apply { givenRoomInfo(info) }
        return checkNotNull(sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope))
    }

    private fun TestScope.sessionsOn(room: BaseRoom): MatrixCallSessions {
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        val dispatcher = StandardTestDispatcher(testScheduler)
        return MatrixCallSessions(
            matrixClientProvider = FakeMatrixClientProvider { Result.success(client) },
            transportFactory = { _, _, _ -> error("no transport here") },
            audio = FakeCallAudio(CallLog()),
            dispatcher = { dispatcher },
            clock = { testScheduler.currentTime },
        )
    }
}
