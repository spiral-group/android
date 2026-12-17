/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import io.element.android.features.call.test.FakeCurrentCallTracker
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.impl.audio.CallTonePlayer
import io.element.android.features.spiralcall.impl.session.CallConfig
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.FakeCallTransport
import io.element.android.features.spiralcall.impl.session.FakeSpiralRtcSession
import io.element.android.features.spiralcall.impl.session.OWN_USER
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.push.test.notifications.FakeOnMissedCallNotificationHandler
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

val ME = SessionId(OWN_USER)

/** A new outgoing call's id, as its screen mints it. */
fun anId(): String = java.util.UUID.randomUUID().toString()
val ROOM = RoomId("!dm:spiral.test")
val OTHER_ROOM = RoomId("!other:spiral.test")
val THIRD_ROOM = RoomId("!third:spiral.test")

/** A ring of [eventId] in [room] that the caller's server stamped at [timestamp], ringing [lengthMs]. */
fun aRing(eventId: String = "\$ring1", room: RoomId = ROOM, timestamp: Long = 1_700_000_000_000, lengthMs: Long = 30_000, isVideo: Boolean = false) =
    IncomingRing(
        sessionId = ME,
        roomId = room,
        eventId = EventId(eventId),
        senderId = UserId(PEER_USER),
        roomName = "Mira",
        senderName = "Mira",
        avatarUrl = null,
        notificationChannelId = "RINGING",
        timestamp = timestamp,
        expirationTimestamp = timestamp + lengthMs,
        textContent = null,
        isVideo = isVideo,
    )

class FakeCallRoom : CallRoom {
    val roomCalls = MutableStateFlow(RoomCall(hasCall = true, isOtherDeviceOfMineIn = false))
    val roomDeclines = MutableSharedFlow<UserId>()
    var isCollected = false
    var isClosed = false
    override val calls: Flow<RoomCall> = roomCalls.onStart { isCollected = true }

    override suspend fun declines(eventId: EventId): Flow<UserId> = roomDeclines

    override fun close() {
        isClosed = true
    }
}

class FakeCallRooms : CallRooms {
    var isSignedIn = true
    val rooms = mutableMapOf(ROOM to FakeCallRoom(), OTHER_ROOM to FakeCallRoom(), THIRD_ROOM to FakeCallRoom())
    var openDelay: Duration = Duration.ZERO
    var declineResult: suspend () -> Boolean = { true }
    val declined = mutableListOf<EventId>()

    override suspend fun isSignedIn(sessionId: SessionId) = isSignedIn

    var isDm: Boolean? = true

    var isDmDelay: Duration = Duration.ZERO

    override suspend fun isDm(sessionId: SessionId, roomId: RoomId): Boolean? {
        delay(isDmDelay)
        return isDm
    }

    override suspend fun open(sessionId: SessionId, roomId: RoomId): CallRoom? {
        delay(openDelay)
        return rooms[roomId]
    }

    override suspend fun decline(sessionId: SessionId, roomId: RoomId, eventId: EventId): Boolean {
        declined += eventId
        return declineResult()
    }
}

class FakeRingPresenter : RingPresenter {
    data class Shown(val call: CallRef, val waiting: Boolean, val remainingMs: Long, val deadline: Long)

    val shown = mutableListOf<Shown>()
    val cleared = mutableListOf<String>()
    var clearedAny = 0

    /** The ring whose notification is up now. */
    var current: String? = null

    override suspend fun show(call: CallRef, ring: IncomingRing, waiting: Boolean, remainingMs: Long, deadlineElapsedMs: Long) {
        shown += Shown(call, waiting, remainingMs, deadlineElapsedMs)
        current = call.id
    }

    override fun clear(id: String) {
        cleared += id
        if (current == id) current = null
    }

    override fun clearAny() {
        clearedAny++
        current = null
    }
}

class FakeRingWakeLock : RingWakeLock {
    var heldFor: Duration? = null

    override fun acquire(timeout: Duration) {
        heldFor = timeout
    }

    override fun release() {
        heldFor = null
    }
}

class FakeCallService : CallService {
    override val taskRemoved = MutableSharedFlow<Unit>()
    var startResult = true
    val started = mutableListOf<String>()
    val dropped = mutableListOf<String>()

    override fun start(callId: String, title: String): Boolean {
        started += callId
        return startResult
    }

    /** What following a call throws, if anything. */
    var followThrows: Exception? = null

    override fun follow(session: CallSession, title: String, scope: CoroutineScope): Job {
        followThrows?.let { throw it }
        return Job()
    }

    /** The calls the notification was made to show, in order. */
    val activated = mutableListOf<String>()

    override fun activate(callId: String) {
        activated += callId
    }

    override fun drop(callId: String) {
        dropped += callId
    }
}

/** The waiting tone's player: what plays now. */
class FakeCallTonePlayer : CallTonePlayer {
    var playing: CallTone? = null
        private set

    override fun play(tone: CallTone) {
        playing = tone
    }

    override fun stop() {
        playing = null
    }
}

/** Real sessions over the session's fakes, one per opened call. */
class FakeCallSessions(private val test: TestScope, private val dispatcher: CoroutineDispatcher, private val audio: FakeCallAudio) : CallSessions {
    val rtcs = mutableMapOf<String, FakeSpiralRtcSession>()
    val discarded = mutableListOf<String>()
    var opens: suspend (id: String) -> Boolean = { true }
    val opened = mutableListOf<String>()
    val log = CallLog()

    /** Every call's microphone switched on or off, as `<call id>:<enabled>`, in the order the engines were told. */
    val microphones = mutableListOf<String>()

    /** How long the engine takes to switch a microphone off. */
    var microphoneOffDelay: Duration = Duration.ZERO

    /** Whether the sessions opened from now on throw from `start()`: their scope can't run anything. */
    var startThrows = false

    /** What the joins of the sessions opened from now on answer; null leaves the fake's own. */
    var join: (suspend (SpiralRtcJoinConfiguration) -> Result<Unit>)? = null

    override suspend fun open(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia, isAnswer: Boolean, scope: CoroutineScope): OpenedCall? {
        if (!opens(id)) return null
        opened += id
        val rtc = FakeSpiralRtcSession(log).also { rtcs[id] = it }
        join?.let { rtc.join = it }
        val session = CallSession(
            id = id,
            config = CallConfig(
                scope = CallScope.DIRECT,
                media = media,
                isAnswer = isAnswer,
                isRoomEncrypted = false,
                notification = if (isAnswer) null else FreshCall.RING,
                freshCall = FreshCall.RING,
            ),
            rtc = rtc,
            transportFactory = { _, _, _ ->
                FakeCallTransport(log).also { transport ->
                    transport.setMicrophone = { enabled ->
                        microphones += "$id:$enabled"
                        if (!enabled) delay(microphoneOffDelay)
                    }
                    transport.silenceMicrophone = { microphones += "$id:silenced" }
                }
            },
            declines = { emptyFlow() },
            audio = audio,
            dispatcher = dispatcher,
            scope = if (startThrows) CoroutineScope(SupervisorJob() + RefusingDispatcher + CoroutineExceptionHandler { _, _ -> }) else scope,
            elapsedRealtime = { test.testScheduler.currentTime },
        )
        return OpenedCall(session, "Mira", null, CallScope.DIRECT, isRoomEncrypted = false, close = {}, discardUnstarted = { discarded += id })
    }
}

/** The registry with every port faked, on the test's clock. */
class Registry(test: TestScope) {
    val dispatcher = StandardTestDispatcher(test.testScheduler)
    val rooms = FakeCallRooms()
    val presenter = FakeRingPresenter()
    val missed = FakeOnMissedCallNotificationHandler()
    val missedEvents = mutableListOf<EventId>()
    val foreground = FakeAppForegroundStateService()
    val wakeLock = FakeRingWakeLock()
    val service = FakeCallService()
    val audio = FakeCallAudio(CallLog())
    val sessions = FakeCallSessions(test, dispatcher, audio)
    val declineWork = mutableListOf<EventId>()
    val sessionObserver = FakeSessionObserver()
    val currentCall = FakeCurrentCallTracker()
    val waitingTone = FakeCallTonePlayer()

    init {
        missed.addMissedCallNotificationLambda = { _, _, event -> missedEvents += event }
    }

    val registry = DefaultCallRegistry(
        appScope = test.backgroundScope,
        callDispatcher = { dispatcher },
        rooms = rooms,
        ringPresenter = presenter,
        missedCalls = missed,
        appForegroundStateService = foreground,
        wakeLock = wakeLock,
        clock = { test.testScheduler.currentTime },
        sessions = sessions,
        service = service,
        audio = audio,
        declineWork = { _, _, event -> declineWork += event },
        currentCallTracker = currentCall,
        waitingTone = waitingTone,
        sessionObserver = sessionObserver,
    )

    /** The id of the ring showing now. */
    val ringingId: String? get() = registry.slots.value.ringing?.id
}

/** A dispatcher that runs nothing: every launch on it throws at once. */
private object RefusingDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = throw IllegalStateException("no thread")
}
