/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.RoomMembershipObserver
import io.element.android.libraries.matrix.api.room.StateEventType
import io.element.android.libraries.matrix.api.room.join.JoinRule
import io.element.android.libraries.matrix.api.spiral.SpiralAgentGrantException
import io.element.android.libraries.matrix.impl.fixtures.factories.aRoomInfoMapper
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomListService
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomMembersIterator
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiThreadListService
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimeline
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.ClientException
import org.matrix.rustcomponents.sdk.RoomMembersIterator
import org.matrix.rustcomponents.sdk.TimelineFilter
import uniffi.matrix_sdk_ui.TimelineEventFilter

class JoinedRustRoomSpiralTest {
    private val localAgent = UserId("@assistant-bob:${A_SESSION_ID.domainName}")
    private val calls = mutableListOf<String>()

    @Test
    fun `a local agent may keep its state before it is invited`() = runTest {
        val room = createJoinedRustRoom(grant = { true })
        assertThat(room.inviteUserById(localAgent).isSuccess).isTrue()
        assertThat(calls).containsExactly("grant [com.spiral.tools, io.element.functional_members]", "invite $localAgent").inOrder()
    }

    @Test
    fun `an agent is invited by a user who may not edit the power levels`() = runTest {
        val room = createJoinedRustRoom(grant = { false })
        assertThat(room.inviteUserById(localAgent).isSuccess).isTrue()
        assertThat(calls.last()).isEqualTo("invite $localAgent")
    }

    @Test
    fun `an agent whose grant failed is not invited`() = runTest {
        val room = createJoinedRustRoom(grant = { throw ClientException.Generic("offline", null) })
        assertThat(room.inviteUserById(localAgent).exceptionOrNull()).isInstanceOf(SpiralAgentGrantException::class.java)
        assertThat(calls).hasSize(1)
    }

    @Test
    fun `people and agents of other servers are granted nothing`() = runTest {
        val room = createJoinedRustRoom(grant = { true })
        val person = UserId("@bob:${A_SESSION_ID.domainName}")
        val stranger = UserId("@assistant-bob:elsewhere.org")
        room.inviteUserById(person)
        room.inviteUserById(stranger)
        assertThat(calls).containsExactly("invite $person", "invite $stranger").inOrder()
    }

    @Test
    fun `every timeline of messages takes the injected filter`() = runTest {
        val filters = mutableListOf<TimelineFilter>()
        val injected = TimelineEventFilter.Exclude(emptyList())
        val room = createJoinedRustRoom(
            timelineEventFilterFactory = object : TimelineEventFilterFactory {
                override fun create(joinRule: JoinRule?, isEncrypted: Boolean?, excludedStateTypes: List<StateEventType>) = injected
            },
            onTimeline = filters::add,
        )
        room.createTimeline(CreateTimelineParams.Focused(AN_EVENT_ID)).getOrThrow()
        room.createTimeline(CreateTimelineParams.PinnedOnly).getOrThrow()
        room.createTimeline(CreateTimelineParams.Threaded(A_THREAD_ID)).getOrThrow()
        assertThat(filters).hasSize(3)
        filters.forEach { assertThat((it as TimelineFilter.EventFilter).filter).isSameInstanceAs(injected) }
    }

    // Staging day 2026-12-10, D3: with the room open, an agent the hint named just after its join stayed counted among the people
    @Test
    fun `the members are read again when the member hint names other members, and only then`() = runTest {
        var reads = 0
        val innerRoom = aFakeFfiRoom(getMembersNoSync = {
            reads++
            FakeFfiRoomMembersIterator()
        })
        createJoinedRustRoom(innerRoom = innerRoom)
        runCurrent()
        assertThat(reads).isEqualTo(0)
        innerRoom.givenRoomInfoUpdate(aRustRoomInfo(serviceMembers = listOf(localAgent.value)))
        runCurrent()
        assertThat(reads).isEqualTo(1)
        // Another change of the room, the same hint
        innerRoom.givenRoomInfoUpdate(aRustRoomInfo(serviceMembers = listOf(localAgent.value), displayName = "Renamed"))
        runCurrent()
        assertThat(reads).isEqualTo(1)
    }

    // The live run saw the hint 124 ms after the agent's join, while the join's own member read may still be under way
    @Test
    fun `a hint that arrives during a member read under way is read after it, not skipped`() = runTest {
        var reads = 0
        val readMayEnd = CompletableDeferred<Unit>()
        val innerRoom = aFakeFfiRoom(
            getMembersNoSync = {
                reads++
                FakeFfiRoomMembersIterator()
            },
            getMembers = { FakeFfiRoomMembersIterator() },
            // The first read waits until the hint has arrived
            membersNoSyncWait = { if (reads == 0) readMayEnd.await() },
        )
        val room = createJoinedRustRoom(innerRoom = innerRoom)
        runCurrent()
        backgroundScope.launch { room.updateMembers() }
        runCurrent()
        innerRoom.givenRoomInfoUpdate(aRustRoomInfo(serviceMembers = listOf(localAgent.value)))
        runCurrent()
        readMayEnd.complete(Unit)
        runCurrent()
        assertThat(reads).isEqualTo(2)
    }

    private fun TestScope.aFakeFfiRoom(
        grant: () -> Boolean = { true },
        onTimeline: (TimelineFilter) -> Unit = {},
        getMembersNoSync: () -> RoomMembersIterator = { lambdaError() },
        getMembers: () -> RoomMembersIterator = { lambdaError() },
        membersNoSyncWait: suspend () -> Unit = {},
    ) = FakeFfiRoom(
        getMembersNoSync = getMembersNoSync,
        getMembers = getMembers,
        membersNoSyncWait = membersNoSyncWait,
        testScope = backgroundScope,
        allowStateTypesAtDefaultLevelLambda = {
            calls.add("grant $it")
            grant()
        },
        inviteUserByIdLambda = { calls.add("invite $it") },
        timelineWithConfigurationLambda = {
            onTimeline(it.filter)
            FakeFfiTimeline()
        },
        threadListServiceLambda = { FakeFfiThreadListService() },
    )

    private fun TestScope.createJoinedRustRoom(
        grant: () -> Boolean = { true },
        timelineEventFilterFactory: TimelineEventFilterFactory = SpiralTimelineEventFilterFactory(),
        onTimeline: (TimelineFilter) -> Unit = {},
        innerRoom: FakeFfiRoom = aFakeFfiRoom(grant, onTimeline),
    ): JoinedRustRoom {
        val dispatchers = testCoroutineDispatchers()
        return JoinedRustRoom(
            baseRoom = RustBaseRoom(
                sessionId = A_SESSION_ID,
                deviceId = A_DEVICE_ID,
                innerRoom = innerRoom,
                coroutineDispatchers = dispatchers,
                roomSyncSubscriber = RoomSyncSubscriber(FakeFfiRoomListService(), dispatchers),
                roomMembershipObserver = RoomMembershipObserver(),
                sessionCoroutineScope = backgroundScope,
                roomInfoMapper = aRoomInfoMapper(),
                initialRoomInfo = aRoomInfo(),
            ),
            liveInnerTimeline = FakeFfiTimeline(),
            notificationSettingsService = FakeNotificationSettingsService(),
            coroutineDispatchers = dispatchers,
            systemClock = FakeSystemClock(),
            roomContentForwarder = RoomContentForwarder(FakeFfiRoomListService()),
            featureFlagService = FakeFeatureFlagService(),
            timelineEventFilterFactory = timelineEventFilterFactory,
        )
    }
}
