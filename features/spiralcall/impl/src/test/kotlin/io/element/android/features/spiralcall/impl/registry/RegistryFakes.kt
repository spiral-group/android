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
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.features.spiralcall.impl.audio.CallTonePlayer
import io.element.android.features.spiralcall.impl.session.CallConfig
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.FakeCallTransport
import io.element.android.features.spiralcall.impl.session.FakeSpiralRtcSession
import io.element.android.features.spiralcall.impl.session.OWN_USER
import io.element.android.features.spiralcall.impl.session.PEER_USER
import io.element.android.features.spiralcall.impl.telecom.CallTelecom
import io.element.android.features.spiralcall.impl.telecom.TelecomActions
import io.element.android.features.spiralcall.impl.telecom.TelecomAudioListener
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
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

/** A second account signed in on this phone. */
val OTHER_ME = SessionId("@other-me:spiral.test")

/** A new outgoing call's id, as its screen mints it. */
fun anId(): String = java.util.UUID.randomUUID().toString()
val ROOM = RoomId("!dm:spiral.test")
val OTHER_ROOM = RoomId("!other:spiral.test")
val THIRD_ROOM = RoomId("!third:spiral.test")

/** A ring of [eventId] in [room] that the caller's server stamped at [timestamp], ringing [lengthMs]. */
fun aRing(
    eventId: String = "\$ring1",
    room: RoomId = ROOM,
    timestamp: Long = 1_700_000_000_000,
    lengthMs: Long = 30_000,
    isVideo: Boolean = false,
    session: SessionId = ME,
    sender: String = PEER_USER,
) =
    IncomingRing(
        sessionId = session,
        roomId = room,
        eventId = EventId(eventId),
        senderId = UserId(sender),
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
    val otherDevice = MutableStateFlow<Boolean?>(false)
    val roomDeclines = MutableSharedFlow<UserId>()
    var isCollected = false
    var isClosed = false
    override val otherDeviceOfMineIn: Flow<Boolean?> = otherDevice.onStart { isCollected = true }

    /** The SDK's room-info updates, each one a tick. */
    val roomUpdates = MutableSharedFlow<Unit>()
    override val updates: Flow<Unit> = roomUpdates

    override suspend fun declines(eventId: EventId): Flow<UserId> = roomDeclines

    /** What Rust says of a ring here; a room that never synced the call by default. */
    var ringState: suspend (SpiralRtcRing) -> Result<SpiralRingState> = { Result.success(SpiralRingState.NOT_SYNCED_YET) }

    /** Every ring Rust was asked about, in order. */
    val ringStatesAsked = mutableListOf<SpiralRtcRing>()

    override suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState> {
        ringStatesAsked += ring
        return ringState.invoke(ring)
    }

    override fun close() {
        isClosed = true
    }
}

class FakeCallRooms : CallRooms {
    var isSignedIn = true
    val rooms = mutableMapOf(ROOM to FakeCallRoom(), OTHER_ROOM to FakeCallRoom(), THIRD_ROOM to FakeCallRoom())
    var openDelay: Duration = Duration.ZERO
    var declineResult: suspend () -> DeclineSend = { DeclineSend.SENT }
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

    override suspend fun decline(sessionId: SessionId, roomId: RoomId, eventId: EventId): DeclineSend {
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

class FakeEarScreen : EarScreen {
    var isWatching = false
        private set

    /** Every change asked for, in order. */
    val asked = mutableListOf<Boolean>()

    override fun watch() {
        isWatching = true
        asked += true
    }

    override fun stop() {
        isWatching = false
        asked += false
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

    /** The calls whose screen was opened on their end. */
    val endsShown = mutableListOf<String>()

    override fun showEnd(callId: String) {
        endsShown += callId
    }

    /** The calls whose end a notification was asked to say, in order. */
    val endsNotified = mutableListOf<String>()

    override suspend fun notifyEnd(call: CallSnapshot) {
        endsNotified += call.id
    }

    /** The rooms whose refused call's notification was cleared, in order. */
    val endsCleared = mutableListOf<Pair<SessionId, RoomId>>()

    override fun clearEnd(sessionId: SessionId, roomId: RoomId) {
        endsCleared += sessionId to roomId
    }

    /** The accounts whose refused calls' notifications were all cleared. */
    val sessionsCleared = mutableListOf<SessionId>()

    override fun clearEnds(sessionId: SessionId) {
        sessionsCleared += sessionId
    }
}

/** Telecom as the registry sees it: the steps it was told, and its commands to drive the registry with. */
class FakeCallTelecom : CallTelecom {
    lateinit var actions: TelecomActions
    val steps = mutableListOf<TelecomStep>()
    val connected = mutableListOf<String>()
    var slots = Slots()
    val held = mutableSetOf<String>()

    override fun bind(actions: TelecomActions) {
        this.actions = actions
    }

    override fun update(steps: List<TelecomStep>, slots: Slots) {
        this.steps += steps
        this.slots = slots
    }

    override fun connected(id: String) {
        connected += id
    }

    val rang = mutableListOf<Pair<String, SpiralCallQuery>>()

    override fun rang(id: String, ring: SpiralCallQuery) {
        rang += id to ring
    }

    override fun holds(id: String) = id in held

    override fun setAudioListener(listener: TelecomAudioListener) = Unit

    override fun requestEndpoint(id: String, key: String) = Unit

    override fun phoneCallOver() = Unit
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
    val transports = mutableMapOf<String, FakeCallTransport>()
    val discarded = mutableListOf<String>()
    var opens: suspend (id: String) -> Boolean = { true }
    val opened = mutableListOf<String>()
    val log = CallLog()

    /** Every call's microphone switched on or off, as `<call id>:<enabled>`, in the order the engines were told. */
    val microphones = mutableListOf<String>()

    /** How long the engine takes to switch a microphone off. */
    var microphoneOffDelay: Duration = Duration.ZERO

    /** What the cameras of the sessions opened from now on do; null leaves the fake's own. */
    var setCamera: (suspend (Boolean) -> Unit)? = null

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
                hasRoomCall = false,
                freshCall = FreshCall.RING,
            ),
            rtc = rtc,
            transportFactory = { _, _, _ ->
                FakeCallTransport(log).also { transport ->
                    transports[id] = transport
                    setCamera?.let { transport.setCamera = it }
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
            isMediaUnencrypted = { _, _ -> false },
            startRings = { isAnswer, _ -> !isAnswer },
            translation = FakeSpiralCallTranslation(),
            appLanguage = { "en" },
        )
        return OpenedCall(
            session,
            "Mira",
            null,
            CallScope.DIRECT,
            isRoomEncrypted = false,
            peer = UserId(PEER_USER),
            close = {},
            discardUnstarted = { discarded += id },
        )
    }
}

/** The rings spent here, as the file keeps them across the process's death: a new [Registry] over the same one is a new process. */
class FakeSpentRings : SpentRings {
    val spent = mutableMapOf<SessionId, MutableList<EventId>>()
    var readFailure: Exception? = null

    override suspend fun isSpent(sessionId: SessionId, eventId: EventId): Boolean {
        readFailure?.let { throw it }
        return spent[sessionId].orEmpty().contains(eventId)
    }

    override suspend fun spend(sessionId: SessionId, eventIds: List<EventId>) {
        spent.getOrPut(sessionId) { mutableListOf() } += eventIds
    }

    override suspend fun forget(sessionId: SessionId) {
        spent.remove(sessionId)
    }
}

/** The registry with every port faked, on the test's clock. [spentRings] is what a process before this one left. */
class Registry(test: TestScope, val spentRings: FakeSpentRings = FakeSpentRings()) {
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
    val declineWork = mutableListOf<DeclineRequest>()
    val clock = CallClock { test.testScheduler.currentTime }
    val declines = CallDeclines(rooms, clock)
    val sessionObserver = FakeSessionObserver()
    val currentCall = FakeCurrentCallTracker()
    val waitingTone = FakeCallTonePlayer()
    val telecom = FakeCallTelecom()
    val earScreen = FakeEarScreen()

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
        clock = clock,
        sessions = sessions,
        service = service,
        audio = audio,
        declineWork = { request -> declineWork += request },
        declines = declines,
        currentCallTracker = currentCall,
        waitingTone = waitingTone,
        sessionObserver = sessionObserver,
        telecom = telecom,
        spentRings = spentRings,
        earScreen = earScreen,
    )

    /** The id of the ring showing now. */
    val ringingId: String? get() = registry.slots.value.ringing?.id
}

/** A dispatcher that runs nothing: every launch on it throws at once. */
private object RefusingDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = throw IllegalStateException("no thread")
}
