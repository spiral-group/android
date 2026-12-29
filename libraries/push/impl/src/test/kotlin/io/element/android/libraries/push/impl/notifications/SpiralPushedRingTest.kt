/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_TIMESTAMP
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.notification.aNotificationData
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRtcSession
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.appnavstate.impl.DefaultAppForegroundStateService
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What a call's push does (Android 1.0.1): Rust's ring state says whether it rings, and nothing is laid over it. One test for each
 * state a ring can be in; the first ones for each way the push can find the app: in front, in the background or just started by it.
 * [HeardRoom] is a room whose call state arrives while the ring waits.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpiralPushedRingTest {
    @Test
    fun `live, it rings at once`() = inEveryApp { foreground ->
        val room = HeardRoom(isCallInInfo = true) { LIVE }
        val event = resolver(room, foreground).ring()
        assertThat(event).isInstanceOf(NotifiableRingingCallEvent::class.java)
        assertThat((event as NotifiableRingingCallEvent).expirationTimestamp).isEqualTo(RING_END)
        assertAtOnce()
        assertThat(room.asked).contains(SpiralRtcRing(A_USER_ID_2, A_TIMESTAMP, AN_EVENT_ID))
    }

    /** The room's info comes a moment after Rust's store; it is only waited for to know who of mine is in the call. */
    @Test
    fun `live and not in the room's info yet, it rings within a second`() = runTest {
        assertThat(resolver(HeardRoom { LIVE }).ring()).isInstanceOf(NotifiableRingingCallEvent::class.java)
        assertThat(currentTime).isLessThan(1_000)
    }

    /** To the room's flag an assistant left alone is a call still. */
    @Test
    fun `over, it is missed at once, though only the caller's assistant is left in the call`() = inEveryApp { foreground ->
        val strings = FakeStringProvider()
        val room = HeardRoom(isCallInInfo = true) { ENDED }
        val event = resolver(room, foreground, strings).ring()
        assertThat((event as NotifiableMessageEvent).noisy).isTrue()
        assertThat(strings.lastResIdParam).isEqualTo(SpiralStrings.notification_missed_call)
        assertAtOnce()
    }

    @Test
    fun `not synced yet, it rings the moment the call shows up`() = inEveryApp { foreground ->
        val room = HeardRoom { NOT_SYNCED_YET }
        val event = async { resolver(room, foreground).ring() }
        advanceTimeBy(2.seconds)
        assertThat(event.isCompleted).isFalse()
        room.heard { LIVE }
        advanceTimeBy(1.seconds)
        assertThat(event.isCompleted).isTrue()
        assertThat(event.await()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `not synced yet, it is missed the moment its end shows up, never rung`() = inEveryApp { foreground ->
        val room = HeardRoom { NOT_SYNCED_YET }
        val event = async { resolver(room, foreground).ring() }
        advanceTimeBy(2.seconds)
        room.heard { ENDED }
        advanceTimeBy(1.seconds)
        assertThat(event.isCompleted).isTrue()
        assertThat(event.await()).isInstanceOf(NotifiableMessageEvent::class.java)
    }

    /** The slow network, the phone just awake: the caller still calls, and iPhone rings. */
    @Test
    fun `never synced, it rings after 5 s, no missed call`() = inEveryApp { foreground ->
        val room = HeardRoom { NOT_SYNCED_YET }
        val event = async { resolver(room, foreground).ring() }
        advanceTimeBy(4.9.seconds)
        room.heard { NOT_SYNCED_YET }
        runCurrent()
        assertThat(event.isCompleted).isFalse()
        advanceTimeBy(0.2.seconds)
        assertThat(event.isCompleted).isTrue()
        assertThat(event.await()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `a state that can't be read is one not synced yet, asked again, then it rings`() = runTest {
        val room = HeardRoom(failsFirst = 1) { LIVE }
        val event = async { resolver(room).ring() }
        advanceTimeBy(1.seconds)
        assertThat(event.isCompleted).isFalse()
        room.heard { LIVE }
        advanceTimeBy(1.seconds)
        assertThat(event.isCompleted).isTrue()
        assertThat(event.await()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `a state that can never be read rings after 5 s`() = runTest {
        val event = async { resolver(HeardRoom(failsFirst = Int.MAX_VALUE) { LIVE }).ring() }
        advanceTimeBy(4.9.seconds)
        assertThat(event.isCompleted).isFalse()
        advanceTimeBy(0.2.seconds)
        assertThat(event.await()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    /** A read stuck in the store, or a room the SDK looks for until its whole list has come: 5 s is all of it. */
    @Test
    fun `whatever takes its time, a ring waits 5 s and no longer`() = runTest {
        val stuckRead = HeardRoom { awaitCancellation() }
        val read = async { resolver(stuckRead).ring() }
        val stuckRoom = object : MatrixClient by FakeMatrixClient() {
            override suspend fun getRoom(roomId: RoomId): BaseRoom? = awaitCancellation()
        }
        val lookup = async { resolver(stuckRoom).ring() }
        advanceTimeBy(5.1.seconds)
        assertThat(read.isCompleted).isTrue()
        assertThat(read.await()).isInstanceOf(NotifiableRingingCallEvent::class.java)
        assertThat(lookup.isCompleted).isTrue()
        assertThat(lookup.await()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `a room this device doesn't know rings at once, on the event's own time`() = inEveryApp { foreground ->
        val event = resolver(FakeMatrixClient(), foreground).ring()
        assertThat((event as NotifiableRingingCallEvent).expirationTimestamp).isEqualTo(RING_END)
        assertAtOnce()
    }

    /** The gate behind the resolver then shows nothing for an account that signed out (`SpiralMatrixPushGate`). */
    @Test
    fun `an account that is gone doesn't ring`() = runTest {
        val resolver = resolver(FakeMatrixClientProvider(getClient = { Result.failure(IllegalStateException("gone")) }))
        assertThat(resolver.ring()).isInstanceOf(NotifiableMessageEvent::class.java)
        assertAtOnce()
    }

    @Test
    fun `answered on another device of mine, it doesn't ring and is silent`() = inEveryApp { foreground ->
        val room = HeardRoom(isCallInInfo = true, inCall = listOf(mine("TABLET"), theirs())) { LIVE }
        val event = resolver(room, foreground).ring()
        assertThat((event as NotifiableMessageEvent).noisy).isFalse()
        assertAtOnce()
    }

    /** The call and my tablet in it come in one sync; the room's info is told of it a moment after Rust's store. */
    @Test
    fun `answered on another device while the ring waited, it never rings here`() = runTest {
        val room = HeardRoom(inCall = listOf(mine("TABLET"), theirs())) { NOT_SYNCED_YET }
        val event = async { resolver(room).ring() }
        advanceTimeBy(2.seconds)
        room.heard { LIVE }
        delay(20.milliseconds)
        room.showCallInInfo()
        advanceTimeBy(1.seconds)
        assertThat(event.isCompleted).isTrue()
        assertThat((event.await() as NotifiableMessageEvent).noisy).isFalse()
    }

    @Test
    fun `this device's own membership, left from its last call, answers nothing`() = runTest {
        val room = HeardRoom(isCallInInfo = true, inCall = listOf(mine(A_DEVICE_ID.value), theirs())) { LIVE }
        assertThat(resolver(room).ring()).isInstanceOf(NotifiableRingingCallEvent::class.java)
    }

    @Test
    fun `a ring whose own time is over doesn't ring, and asks nothing`() = inEveryApp { foreground ->
        val room = HeardRoom { LIVE }
        val event = resolver(room, foreground).ring(expiresAt = A_TIMESTAMP)
        assertThat(event).isInstanceOf(NotifiableMessageEvent::class.java)
        assertThat(room.asked).isEmpty()
        assertAtOnce()
    }

    /** No network in a lift: the push's work is tried again later, when the caller has long given up. */
    @Test
    fun `a push that waited on this phone past its ring's time is missed when Rust can't tell`() = inEveryApp { foreground ->
        val room = HeardRoom { NOT_SYNCED_YET }
        assertThat(resolver(room, foreground).ring(landedAt = NOW - 30_000)).isInstanceOf(NotifiableMessageEvent::class.java)
        assertThat(room.asked).isNotEmpty()
    }

    @Test
    fun `a push that waited past its ring's time rings into a call that still goes on`() = inEveryApp { foreground ->
        val room = HeardRoom(isCallInInfo = true) { LIVE }
        assertThat(resolver(room, foreground).ring(landedAt = NOW - 30_000)).isInstanceOf(NotifiableRingingCallEvent::class.java)
        assertAtOnce()
    }

    @Test
    fun `a push that waited less than its ring lasts rings, also when the phone's clock went back meanwhile`() = runTest {
        listOf(NOW - 29_000, NOW + 3_600_000, null).forEach { landedAt ->
            val event = resolver(HeardRoom(isCallInInfo = true) { LIVE }).ring(landedAt = landedAt)
            assertThat(event).isInstanceOf(NotifiableRingingCallEvent::class.java)
        }
    }

    /** The registry says a ring is over: a caller who hung up is missed now, not in 5 s. */
    @Test
    fun `the missed call of a ring that is over asks Rust nothing and waits for nothing`() = inEveryApp { foreground ->
        val strings = FakeStringProvider()
        val room = HeardRoom { NOT_SYNCED_YET }
        val event = resolver(room, foreground, strings).ring(forceNotify = true)
        assertThat((event as NotifiableMessageEvent).noisy).isTrue()
        assertThat(strings.lastResIdParam).isEqualTo(SpiralStrings.notification_missed_call)
        assertThat(room.asked).isEmpty()
        assertAtOnce()
    }

    @Test
    fun `the missed call of a ring over during another call says so, at once`() = runTest {
        val strings = FakeStringProvider()
        resolver(HeardRoom { NOT_SYNCED_YET }, strings = strings).ring(forceNotify = true, duringCall = true)
        assertThat(strings.lastResIdParam).isEqualTo(SpiralStrings.notification_missed_call_while_in_call)
        assertAtOnce()
    }

    @Test
    fun `the missed call of a ring I answered on another device is silent`() = runTest {
        val room = HeardRoom(isCallInInfo = true, inCall = listOf(mine("TABLET"), theirs())) { LIVE }
        val event = resolver(room).ring(forceNotify = true)
        assertThat((event as NotifiableMessageEvent).noisy).isFalse()
        assertAtOnce()
    }

    @Test
    fun `the missed call in a room the SDK still looks for doesn't wait for it`() = runTest {
        val client = object : MatrixClient by FakeMatrixClient() {
            override suspend fun getRoom(roomId: RoomId): BaseRoom? = awaitCancellation()
        }
        val event = async { resolver(client).ring(forceNotify = true) }
        advanceTimeBy(1.1.seconds)
        assertThat(event.isCompleted).isTrue()
        assertThat(event.await()).isInstanceOf(NotifiableMessageEvent::class.java)
    }

    /** The app counts who holds the sync on: one hold taken, one let go, whoever else holds it, and however the wait ends. */
    @Test
    fun `the sync is held on while a ring waits, and let go exactly once`() = runTest {
        val service = DefaultAppForegroundStateService()
        // Another push's sync is on when the ring comes, and ends after it
        service.updateIsSyncingNotificationEvent(true)
        val ring = async { resolver(HeardRoom { NOT_SYNCED_YET }, service).ring() }
        runCurrent()
        service.updateIsSyncingNotificationEvent(false)
        assertThat(service.isSyncingNotificationEvent.value).isTrue()
        ring.await()
        assertThat(service.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `a ring whose work is cancelled lets the sync go`() = runTest {
        val service = DefaultAppForegroundStateService()
        val ring = launch { resolver(HeardRoom { NOT_SYNCED_YET }, service).ring() }
        advanceTimeBy(1.seconds)
        assertThat(service.isSyncingNotificationEvent.value).isTrue()
        ring.cancelAndJoin()
        assertThat(service.isSyncingNotificationEvent.value).isFalse()
    }

    /** A room as the ring's push finds it. [failsFirst]: how many of the first reads fail. */
    private class HeardRoom(
        isCallInInfo: Boolean = false,
        private val inCall: List<SpiralRtcMembership> = listOf(theirs()),
        private var failsFirst: Int = 0,
        private var state: suspend () -> SpiralRingState,
    ) {
        val asked = mutableListOf<SpiralRtcRing>()
        private val updates = MutableSharedFlow<Unit>()
        private val infoInCall = aRoomInfo(hasRoomCall = true, activeRoomCallParticipants = inCall.map { it.userId }.distinct())

        val room = FakeBaseRoom(
            sessionId = A_SESSION_ID,
            roomId = A_ROOM_ID,
            initialRoomInfo = if (isCallInInfo) infoInCall else aRoomInfo(hasRoomCall = false),
            spiral = object : SpiralRoom by FakeSpiralRoom(
                roomInfoUpdates = updates,
                createRtcSessionResult = { Result.success(FakeSpiralRtcSession(membershipsResult = { Result.success(inCall) })) },
            ) {
                override suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState> {
                    asked += ring
                    return if (failsFirst-- > 0) Result.failure(IllegalStateException("store closed")) else Result.success(state())
                }
            },
        )

        /** A sync brings what Rust answers by from now on. */
        suspend fun heard(state: suspend () -> SpiralRingState) {
            this.state = state
            updates.emit(Unit)
        }

        fun showCallInInfo() = room.givenRoomInfo(infoInCall)
    }

    /** [body] for the app in front and in the background; one the push just started is in the background too. */
    private fun inEveryApp(body: suspend TestScope.(AppForegroundStateService) -> Unit) = listOf(true, false).forEach { isInFront ->
        runTest { body(FakeAppForegroundStateService(initialForegroundValue = isInFront)) }
    }

    /** No wait but the fakes' own milliseconds. */
    private fun TestScope.assertAtOnce() = assertWithMessage("ms until decided").that(currentTime).isLessThan(100)

    private suspend fun CallNotificationEventResolver.ring(
        expiresAt: Long = RING_END,
        forceNotify: Boolean = false,
        duringCall: Boolean = false,
        landedAt: Long? = NOW,
    ): NotifiableEvent = resolveEvent(
        A_SESSION_ID,
        aNotificationData(content = NotificationContent.MessageLike.RtcNotification(A_USER_ID_2, RtcNotificationType.RING, CallIntent.AUDIO, expiresAt)),
        forceNotify,
        duringCall,
        landedAt,
    ).getOrThrow()

    private fun resolver(
        room: HeardRoom,
        foreground: AppForegroundStateService = FakeAppForegroundStateService(),
        strings: FakeStringProvider = FakeStringProvider(),
    ) = resolver(FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room.room) }, foreground, strings)

    private fun resolver(
        client: MatrixClient,
        foreground: AppForegroundStateService = FakeAppForegroundStateService(),
        strings: FakeStringProvider = FakeStringProvider(),
    ) = resolver(FakeMatrixClientProvider(getClient = { Result.success(client) }), foreground, strings)

    private fun resolver(
        provider: FakeMatrixClientProvider,
        foreground: AppForegroundStateService = FakeAppForegroundStateService(),
        strings: FakeStringProvider = FakeStringProvider(),
    ) = DefaultCallNotificationEventResolver(strings, SpiralPushedRings(provider, foreground, FakeSystemClock(epochMillisResult = NOW)))

    private companion object {
        val LIVE = SpiralRingState.LIVE
        val ENDED = SpiralRingState.ENDED
        val NOT_SYNCED_YET = SpiralRingState.NOT_SYNCED_YET

        /** The phone's clock, hours ahead of the server's: only how long a push waited here is read from it. */
        const val NOW = A_TIMESTAMP + 10_000_000

        /** The ring's own end: 30 s after its event. */
        const val RING_END = A_TIMESTAMP + 30_000

        fun mine(device: String) = membership(A_SESSION_ID, device)

        fun theirs() = membership(A_USER_ID_2, "PEER")

        private fun membership(user: UserId, device: String) = SpiralRtcMembership(user, DeviceId(device), "${user.value}:$device", null)
    }
}
