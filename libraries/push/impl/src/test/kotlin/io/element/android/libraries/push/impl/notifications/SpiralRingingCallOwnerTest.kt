/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.notification.aNotificationData
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRtcSession
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * K1-K3 § 6.3 rows 6-7: the call registry alone writes `hasRingingCall`; a push resolved meanwhile keeps sync awake with its own
 * flag, given back as it found it, so it can never turn off a ring's sync. A ring whose room isn't known yet still rings, and a
 * ring already over says «Missed call», silently when this user answered it on another device.
 */
class SpiralRingingCallOwnerTest {
    private val anotherDevice = DeviceId("TABLET")

    @Test
    fun `a ring live while another push is resolved keeps its flag, and the resolver uses its own`() = runTest {
        val foreground = FakeAppForegroundStateService(initialHasRingingCall = true)
        val resolving = resolveRing(foreground)
        runCurrent()
        assertThat(foreground.isSyncingNotificationEvent.value).isTrue()
        advanceTimeBy(6.seconds)
        resolving.await()
        assertThat(foreground.hasRingingCall.value).isTrue()
        assertThat(foreground.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `a resolver never sets hasRingingCall, and gives back the syncing flag it found`() = runTest {
        val foreground = FakeAppForegroundStateService(initialHasRingingCall = false, initialIsSyncingNotificationEventValue = true)
        val resolving = resolveRing(foreground)
        runCurrent()
        assertThat(foreground.hasRingingCall.value).isFalse()
        advanceTimeBy(6.seconds)
        resolving.await()
        assertThat(foreground.hasRingingCall.value).isFalse()
        assertThat(foreground.isSyncingNotificationEvent.value).isTrue()
    }

    @Test
    fun `the room's call is waited for 5 s, as iOS`() = runTest {
        val foreground = FakeAppForegroundStateService()
        val info = MutableRoomInfo()
        val resolving = resolveRing(foreground, info.room)
        advanceTimeBy(4.5.seconds)
        info.room.givenRoomInfo(aRoomInfo(hasRoomCall = true))
        assertThat(resolving.await().getOrThrow()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `a room this device doesn't know yet rings on the event's time`() = runTest {
        val client = FakeMatrixClient()
        val result = resolver(FakeAppForegroundStateService(), client).resolveEvent(A_SESSION_ID, ringData())
        assertThat(result.getOrThrow()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `a ring I answered on another device is a silent missed call`() = runTest {
        val room = roomInCall(memberships = listOf(mine(anotherDevice)))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, FakeJoinedRoom(baseRoom = room)) }
        val event = resolver(FakeAppForegroundStateService(), client).resolveEvent(A_SESSION_ID, ringData(), forceNotify = true).getOrThrow()
        assertThat((event as NotifiableMessageEvent).noisy).isFalse()
    }

    // Review of K3b: a push late for a ring I already answered on another device never rings here
    @Test
    fun `a ring I already answered on another device doesn't ring, even with its call still on`() = runTest {
        val room = roomInCall(memberships = listOf(mine(anotherDevice), mine(A_DEVICE_ID)))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, FakeJoinedRoom(baseRoom = room)) }
        val event = resolver(FakeAppForegroundStateService(), client).resolveEvent(A_SESSION_ID, ringData()).getOrThrow()
        assertThat(event).isInstanceOf(NotifiableMessageEvent::class.java)
        assertThat((event as NotifiableMessageEvent).noisy).isFalse()
    }

    // ANDROID-PLAN K3, «mine» means this device: my own membership, however long it lingers after my call, rings
    @Test
    fun `a ring whose only membership of mine is this device's own rings`() = runTest {
        val room = roomInCall(memberships = listOf(mine(A_DEVICE_ID), theirs()))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, FakeJoinedRoom(baseRoom = room)) }
        val event = resolver(FakeAppForegroundStateService(), client).resolveEvent(A_SESSION_ID, ringData()).getOrThrow()
        assertThat(event).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    // A failed read is no answer elsewhere: the ring rings, and the registry's watcher decides later
    @Test
    fun `a ring whose memberships can't be read rings`() = runTest {
        val room = roomInCall(memberships = null)
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, FakeJoinedRoom(baseRoom = room)) }
        val event = resolver(FakeAppForegroundStateService(), client).resolveEvent(A_SESSION_ID, ringData()).getOrThrow()
        assertThat(event).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    /** A room whose call runs with this account in it; [memberships] null: they can't be read. */
    private fun roomInCall(memberships: List<SpiralRtcMembership>?) = FakeBaseRoom(
        sessionId = A_SESSION_ID,
        roomId = A_ROOM_ID,
        initialRoomInfo = aRoomInfo(hasRoomCall = true, activeRoomCallParticipants = listOf(A_SESSION_ID, A_USER_ID_2)),
        spiral = FakeSpiralRoom(
            createRtcSessionResult = {
                Result.success(
                    FakeSpiralRtcSession(
                        membershipsResult = { memberships?.let { Result.success(it) } ?: Result.failure(IllegalStateException("unknown member")) },
                    )
                )
            },
        ),
    )

    private fun mine(device: DeviceId) = SpiralRtcMembership(A_SESSION_ID, device, "${A_SESSION_ID.value}:${device.value}", null)

    private fun theirs() = SpiralRtcMembership(A_USER_ID_2, DeviceId("PEER"), "${A_USER_ID_2.value}:PEER", null)

    @Test
    fun `a missed ring while another call was live says so`() = runTest {
        val strings = FakeStringProvider()
        val room = FakeBaseRoom(sessionId = A_SESSION_ID, roomId = A_ROOM_ID, initialRoomInfo = aRoomInfo(hasRoomCall = false))
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, FakeJoinedRoom(baseRoom = room)) }
        resolver(FakeAppForegroundStateService(), client, strings).resolveEvent(A_SESSION_ID, ringData(), forceNotify = true, duringCall = true)
        assertThat(strings.lastResIdParam).isEqualTo(SpiralStrings.notification_missed_call_while_in_call)
    }

    private class MutableRoomInfo {
        val room = FakeBaseRoom(sessionId = A_SESSION_ID, roomId = A_ROOM_ID, initialRoomInfo = aRoomInfo(hasRoomCall = false))
    }

    private fun ringData() =
        aNotificationData(content = NotificationContent.MessageLike.RtcNotification(A_USER_ID_2, RtcNotificationType.RING, CallIntent.AUDIO, 0))

    private fun resolver(foreground: FakeAppForegroundStateService, client: FakeMatrixClient, strings: FakeStringProvider = FakeStringProvider()) =
        DefaultCallNotificationEventResolver(
            stringProvider = strings,
            appForegroundStateService = foreground,
            clientProvider = FakeMatrixClientProvider(getClient = { Result.success(client) }),
        )

    private fun TestScope.resolveRing(
        foreground: FakeAppForegroundStateService,
        // A room whose call isn't seen yet: the resolver waits its 5 s
        baseRoom: FakeBaseRoom = FakeBaseRoom(sessionId = A_SESSION_ID, roomId = A_ROOM_ID, initialRoomInfo = aRoomInfo(hasRoomCall = false)),
    ) = async {
        val room = FakeJoinedRoom(baseRoom = baseRoom)
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        DefaultCallNotificationEventResolver(
            stringProvider = FakeStringProvider(),
            appForegroundStateService = foreground,
            clientProvider = FakeMatrixClientProvider(getClient = { Result.success(client) }),
        ).resolveEvent(
            A_SESSION_ID,
            aNotificationData(content = NotificationContent.MessageLike.RtcNotification(A_USER_ID_2, RtcNotificationType.RING, CallIntent.AUDIO, 0)),
        )
    }
}
