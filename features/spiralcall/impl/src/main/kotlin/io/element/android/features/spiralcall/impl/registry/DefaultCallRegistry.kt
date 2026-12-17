/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.call.api.CurrentCall
import io.element.android.features.call.api.CurrentCallTracker
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.HoldCause
import io.element.android.features.spiralcall.core.RingOver
import io.element.android.features.spiralcall.core.SlotEffect
import io.element.android.features.spiralcall.core.SlotEvent
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.nextKeptRingExpiryMs
import io.element.android.features.spiralcall.core.reduce
import io.element.android.features.spiralcall.core.ringRemainingMs
import io.element.android.features.spiralcall.core.ringTitle
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.audio.CallTonePlayer
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.push.api.notifications.OnMissedCallNotificationHandler
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The registry (K1–K3 § 6.3): the core's [Slots] and their effects, on the calls' one thread. Upstream's ring defects
 * (W7 § 8.2) are answered here: a ring's time comes from its event's two clocks; each ring has its own timer and watchers,
 * cancelled with it; a ring's room is watched only once its call was seen, and only while the ring still owns its slot;
 * only another device of mine in the room's call is an answer elsewhere; `hasRingingCall` is this class's alone.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<CallRegistry>())
class DefaultCallRegistry(
    @AppCoroutineScope private val appScope: CoroutineScope,
    callDispatcher: CallDispatcher,
    private val rooms: CallRooms,
    private val ringPresenter: RingPresenter,
    private val missedCalls: OnMissedCallNotificationHandler,
    private val appForegroundStateService: AppForegroundStateService,
    private val wakeLock: RingWakeLock,
    private val clock: CallClock,
    private val sessions: CallSessions,
    private val service: CallService,
    private val audio: CallAudio,
    private val declineWork: DeclineWork,
    private val currentCallTracker: CurrentCallTracker,
    /** The waiting tone's own player, over whatever tone the call plays (W7 § 8.4). */
    private val waitingTone: CallTonePlayer,
    sessionObserver: SessionObserver,
) : CallRegistry {
    private val dispatcher = callDispatcher.get()

    /** Everything the registry starts runs on the calls' thread, and outlives every screen. */
    private val scope = CoroutineScope(
        appScope.coroutineContext + dispatcher +
            CoroutineExceptionHandler { _, e -> Timber.e("A step of the calls' registry threw: %s", e.javaClass.simpleName) },
    )

    private val mutableSlots = MutableStateFlow(Slots())
    override val slots: StateFlow<Slots> = mutableSlots.asStateFlow()

    private val mutableCalls = MutableStateFlow<Map<String, CallSnapshot>>(emptyMap())
    override val calls: StateFlow<Map<String, CallSnapshot>> = mutableCalls.asStateFlow()

    private val mutableEnded = MutableStateFlow<Map<String, CallSnapshot>>(emptyMap())
    override val ended: StateFlow<Map<String, CallSnapshot>> = mutableEnded.asStateFlow()

    /** Calls ended by [endAll] (a sign-out, an account switch): their ends aren't kept for the next account. On the calls' thread only. */
    private val endsNotKept = mutableSetOf<String>()

    private val mutableWaitingRing = MutableStateFlow<WaitingRing?>(null)
    override val waitingRing: StateFlow<WaitingRing?> = mutableWaitingRing.asStateFlow()

    /** The call screen is in front and can show a banner: a waiting ring is that banner, not a notification. */
    private val isCallScreenShown = MutableStateFlow(false)
    private var isWaitingTonePlaying = false

    /**
     * One rule for the ring that shows (W7 § 8.4, K3c review M1, L7): it is a waiting ring exactly while a call of ours
     * is on or being answered (active or held and not ending, or accepted); otherwise it is an ordinary ring with its ringtone.
     * Set in every step of the slots, so a ring turns ordinary the moment the call it waited behind stops (its end still on
     * screen), and quiet the moment an answer is on its way.
     */
    private val isRingWaiting = MutableStateFlow(false)

    /** The active call the service last showed: a swap makes the other one its notification's (K1–K3 § 6.4). */
    private var serviceActive: String? = null

    /** What each ring the slots know came with: the showing one and the kept ones. */
    private val rings = mutableMapOf<String, IncomingRing>()

    /** Each showing ring's notification, timer and watchers, cancelled together by its [SlotEffect.ClearRing]. */
    private val ringJobs = mutableMapOf<String, Job>()

    /** The answers and starts under way, by ring id and by room: a second ask joins the first. */
    private val answers = mutableMapOf<String, Deferred<CallStart>>()
    private val starts = mutableMapOf<Pair<String, String>, Starting>()

    /** What each recent start came to, by every id it was asked under (a joined Call's too): a recreated screen reads it. */
    private val startOutcomes = object : LinkedHashMap<String, Starting>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Starting>?) = size > RECENT_STARTS
    }

    /**
     * The user's latest ask (W7 § 8.4): one value, a start, an answer, an open of a call that is on, or none. Read and written
     * on the calls' thread only. A start or an answer registers only while it is the latest ask; one that comes to nothing
     * gives the latest ask back to the newest one it replaced that is still under way; one that does nothing never becomes it.
     */
    private var latestAsk: Ask? = null

    /** The decline each [SlotEffect.SendDecline] sent, for a receiver waiting on it. */
    private val declines = mutableMapOf<String, Deferred<Boolean>>()

    // Written on the calls' thread; read by a screen's controls too
    private val live = ConcurrentHashMap<String, OpenedCall>()

    /**
     * Whether a showing ring's room had a call when its watcher last saw it, by ring id: cleared with the ring, so a value of
     * an earlier ring in the same room never answers for a later one.
     */
    private val knownRoomCalls = mutableMapOf<String, Boolean>()

    private var currentCall: CurrentCall.RoomCall? = null
    private var tick: Job? = null
    private var holdsRingingFlag = false

    init {
        sessionObserver.addListener(object : SessionListener {
            override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) = endAll()
        })
        scope.launch { service.taskRemoved.collect { endAll() } }
    }

    // region Commands

    override fun ring(ring: IncomingRing) {
        scope.launch {
            // A ring handed over as its account signed out: nothing rings (A13 § 9). A store that can't be read isn't a sign-out
            if (!runCatchingExceptions { rooms.isSignedIn(ring.sessionId) }.getOrDefault(true)) return@launch
            val call = CallRef(newId(), ring.sessionId.value, ring.roomId.value, ring.eventId.value)
            rings[call.id] = ring
            feed(SlotEvent.Ring(call, ringRemainingMs(ring.timestamp, ring.expirationTimestamp)))
            forgetRingsNoLongerKnown()
        }
    }

    /*
     * The answer and the start run in the registry's own scope, not the screen's: a screen that goes away meanwhile (Back, a
     * recreation) doesn't cut them in half. Whatever ends them early gives up what they took, the service included.
     */
    override suspend fun answer(id: String): CallStart = withContext(dispatcher) {
        // An answer already under way is the one answer: a recreated screen waits for it rather than starting another
        answers.getOrPut(id) {
            val answering = scope.async { contained(id) { answerNow(id) } }
            answering.invokeOnCompletion { scope.launch { answers.remove(id) } }
            answering
        }
    }.await()

    override suspend fun start(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia): CallStart = withContext(dispatcher) {
        val room = sessionId.value to roomId.value
        // A second Call for a room whose start is still under way is that start (a double tap, or the room called again after
        // another): asked for again, it is the latest ask again, whatever superseded it or gave it up meanwhile
        val starting = starts[room]?.also { joined ->
            joined.isGivenUp = false
            if (joined.isOpening) becomeLatest(joined)
        } ?: Starting(id).also { new ->
            new.outcome = scope.async {
                try {
                    contained(id) { startNow(new, sessionId, roomId, media) }.also { new.result = it }
                } finally {
                    // Out of the room's starts before its outcome completes: a completed start is never joined
                    starts.remove(room, new)
                }
            }
            starts[room] = new
        }
        startOutcomes[id] = starting
        starting.outcome
    }.await()

    override suspend fun startOutcome(id: String): CallStart? = withContext(dispatcher) { startOutcomes[id] }?.outcome?.await()

    override fun abandonStart(id: String) {
        scope.launch {
            val starting = startOutcomes[id] ?: return@launch
            if (starting.result == null) {
                starting.isGivenUp = true
                giveBack(starting)
            } else {
                // Registered, its screen not told yet (End between the register and the screen): its own call, under its own id,
                // hangs up. A start that was a Join, or came to nothing, has no call of its own
                live[starting.id]?.session?.hangUp()
            }
        }
    }

    override fun callScreenShown(isShown: Boolean) {
        isCallScreenShown.value = isShown
    }

    private val mutableIsCallScreenInWindow = MutableStateFlow(false)
    override val isCallScreenInWindow: StateFlow<Boolean> = mutableIsCallScreenInWindow.asStateFlow()

    override fun callScreenInWindow(isInWindow: Boolean) {
        mutableIsCallScreenInWindow.value = isInWindow
    }

    /** The call screens started now; seen until a screen says otherwise, and a call opened later takes the last word. */
    private var startedScreens = 0
    @Volatile private var isCallSeen = true

    @Synchronized
    override fun callScreenStarted() {
        startedScreens++
        tellSeen(true)
    }

    @Synchronized
    override fun callScreenStopped(isRecreating: Boolean) {
        startedScreens = (startedScreens - 1).coerceAtLeast(0)
        if (startedScreens == 0 && !isRecreating) tellSeen(false)
    }

    private fun tellSeen(isSeen: Boolean) {
        isCallSeen = isSeen
        live.values.forEach { it.session.setSeen(isSeen) }
    }

    override fun swap() {
        scope.launch { feed(SlotEvent.Swap(activeCanBeHeld())) }
    }

    /** An outgoing call still ringing out can't be held: a swap or an answer ends it (W7 § 8.4). */
    private fun activeCanBeHeld(): Boolean =
        mutableSlots.value.active?.let { live[it.id]?.session?.state?.value?.state != CallState.RINGING } ?: true

    override fun opened(callId: String) {
        scope.launch { open(callId) }
    }

    /** The person went to call [callId] (its bar, its notification, Join in its room): their latest ask, if it is still on. */
    private fun open(callId: String) {
        if (mutableCalls.value[callId]?.state?.isOver != false) return
        // The held call, opened by its id, is swapped in: its screen comes with the pill of the other one (W7 § 8.4)
        if (mutableSlots.value.held?.id == callId) feed(SlotEvent.Swap(activeCanBeHeld()))
        becomeLatest(Opened(callId))
    }

    override suspend fun clearUnknownRing(id: String) = withContext(dispatcher) {
        val slots = mutableSlots.value
        val isKnown = listOfNotNull(slots.ringing, slots.accepted, slots.active, slots.held).any { it.id == id } || id in answers
        // A notification that outlived its process rings for nothing here: it ends, rather than ringing on unanswerable
        if (!isKnown && slots.ringing == null) ringPresenter.clearAny()
    }

    /** A step that throws ends the answer or the start as gone, logged: never the app (its cleanup ran in its finally). */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun contained(id: String, block: suspend () -> CallStart): CallStart = try {
        block()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Timber.e("A call's start threw: %s", e.javaClass.simpleName)
        Timber.d("Its id: %s", id)
        CallStart.Gone
    }

    private suspend fun answerNow(id: String): CallStart {
        val slots = mutableSlots.value
        // Answered already (a recreated screen asking after its answer ended): the call is there to open
        if (listOfNotNull(slots.active, slots.held).any { it.id == id }) return CallStart.Started(id)
        val call = slots.ringing?.takeIf { it.id == id }
        if (call == null) {
            // A notification that outlived its process rings for nothing here: it ends, rather than ringing on unanswerable
            if (slots.ringing == null) ringPresenter.clearAny()
            return CallStart.Gone
        }
        val ring = rings[id] ?: return CallStart.Gone
        val isDm = runCatchingExceptions { rooms.isDm(ring.sessionId, ring.roomId) }.getOrNull() ?: false
        // The lookup suspended: a ring that ended meanwhile is answered by nothing, and asks for nothing
        if (mutableSlots.value.ringing?.id != id) return CallStart.Gone
        val title = ringTitle(isDm = isDm, roomName = ring.roomName, callerName = ring.senderName ?: ring.senderId.value)
        // The service first, from the visible activity; refused, the ring goes on so another device can answer (§ 6.5)
        if (!service.start(id, title)) return CallStart.ServiceRefused
        // The caller gone as its watcher last saw it: read before the answer clears the ring and what it knew
        val isCallerGone = knownRoomCalls[id] == false
        feed(SlotEvent.Answer(id))
        val media = if (ring.isVideo) CallMedia.VIDEO else CallMedia.AUDIO
        var opened: OpenedCall? = null
        var isHandedOver = false
        var outcome: CallStart = CallStart.Gone
        val ask = Ask(id).also(::becomeLatest)
        try {
            opened = openSession(id, ring.sessionId, ring.roomId, media, isAnswer = true)
            // The call ended meanwhile, or the room is gone, or a later ask took over: nothing is shown (W7 § 8.3)
            if (opened == null || isCallerGone || latestAsk !== ask) return CallStart.Gone
            isHandedOver = true
            outcome = register(call, opened, media)
            return outcome
        } finally {
            if (!isHandedOver) {
                withContext(NonCancellable) {
                    opened?.discard()
                    giveUp(call)
                }
            }
            settle(ask, outcome)
        }
    }

    private suspend fun startNow(starting: Starting, sessionId: SessionId, roomId: RoomId, media: CallMedia): CallStart {
        // A start in the room of a call that is on here (Join in its own room) is that call: an open of it, as by its bar; a held
        // one is swapped in (W7 § 8.4)
        mutableCalls.value.values.firstOrNull { it.sessionId == sessionId && it.roomId == roomId && !it.state.isOver }?.let {
            open(it.id)
            return CallStart.Started(it.id)
        }
        if (audio.isPhoneCallActive.value) return CallStart.PhoneCallActive
        starting.isOpening = true
        becomeLatest(starting)
        val call = CallRef(starting.id, sessionId.value, roomId.value)
        var opened: OpenedCall? = null
        var isHandedOver = false
        var outcome: CallStart = CallStart.Gone
        try {
            opened = openSession(call.id, sessionId, roomId, media, isAnswer = false) ?: return CallStart.Gone
            // The open was the last suspension: from the check to the register is one step (neither suspends)
            if (latestAsk !== starting) return CallStart.Gone
            if (!service.start(call.id, opened.title)) return CallStart.ServiceRefused
            isHandedOver = true
            outcome = register(call, opened, media)
            return outcome
        } finally {
            if (!isHandedOver) withContext(NonCancellable) { opened?.discard() }
            settle(starting, outcome)
        }
    }

    // region The latest ask

    /** [ask] is the user's latest ask now; if it comes to nothing, the one it replaced may be again. */
    private fun becomeLatest(ask: Ask) {
        if (latestAsk === ask) return
        ask.replaced = underWayFrom(latestAsk, ask)
        latestAsk = ask
    }

    /** [ask] is over: one that came to nothing gives the latest ask back. Either way it is given back to no more. */
    private fun settle(ask: Ask, outcome: CallStart) {
        ask.isOver = true
        if (outcome !is CallStart.Started) giveBack(ask)
        ask.replaced = null
    }

    /** The latest ask, if [ask], goes back to the newest ask it replaced that is still under way, or to none. */
    private fun giveBack(ask: Ask) {
        if (latestAsk === ask) latestAsk = underWayFrom(ask.replaced, ask)
    }

    /** The newest ask under way from [from] down its chain, skipping [except]; a chain stays as short as the asks under way. */
    private fun underWayFrom(from: Ask?, except: Ask): Ask? {
        val seen = mutableSetOf<Ask>()
        var back = from
        while (back != null && seen.add(back)) {
            if (back !== except && back.isUnderWay()) return back
            back = back.replaced
        }
        return null
    }

    /** An answer's ask (by its ring's id), and the base of the others. */
    private open class Ask(val id: String) {
        var replaced: Ask? = null
        var isOver = false

        open fun isUnderWay() = !isOver
    }

    /** A start: its outcome, whether it went on to open a call (only then is it an ask), and whether its screen gave it up. */
    private class Starting(id: String) : Ask(id) {
        lateinit var outcome: Deferred<CallStart>

        /** What it came to, once it did: set on the calls' thread before [outcome] completes. */
        var result: CallStart? = null
        var isOpening = false
        var isGivenUp = false

        override fun isUnderWay() = !isOver && !isGivenUp
    }

    /** The screen opened on call [id], which is on: under way while that call is. */
    private inner class Opened(id: String) : Ask(id) {
        override fun isUnderWay() = mutableCalls.value[id]?.state?.isOver == false
    }

    // endregion

    override suspend fun decline(id: String, ring: IncomingRing?): Boolean {
        val sent = withContext(dispatcher) {
            val slots = mutableSlots.value
            when {
                slots.ringing?.id == id || slots.keptRings.any { it.call.id == id } -> {
                    feed(SlotEvent.RingEnded(id, RingOver.DECLINED_HERE))
                    declines.remove(id)
                }
                // The process died while it rang (§ 6.3 row 5): the intent's ring is declined, unless it became a call here
                ring != null && !slots.knows(ring.eventId) -> {
                    ringPresenter.clearAny()
                    sendDecline(ring.sessionId, ring.roomId, ring.eventId)
                }
                else -> null
            }
        }
        return sent?.await() ?: true
    }

    override suspend fun dismissed(id: String, ring: IncomingRing?, deadlineElapsedMs: Long): Boolean {
        // Before the ring's end a swipe is a decline; at or after it the notification timed out (§ 6.3 row 9)
        if (clock.now() < deadlineElapsedMs) return decline(id, ring)
        withContext(dispatcher) {
            // A new process missed nothing: the missed notice was the push's (W1)
            if (mutableSlots.value.ringing?.id == id) feed(SlotEvent.RingEnded(id, RingOver.TIMEOUT))
        }
        return true
    }

    override fun hangUp(id: String) {
        scope.launch { live[id]?.session?.hangUp() }
    }

    override suspend fun endAll() {
        val ending = withContext(dispatcher) {
            // Every ask under way gives up: none is the latest ask now, so none registers after every call hung up
            latestAsk = null
            endsNotKept += live.keys
            mutableEnded.value = emptyMap()
            feed(SlotEvent.EndAll)
            live.values.map { it.session }
        }
        // Bounded: a sign-out waits for the calls' teardown, never for a teardown stuck on the network
        withTimeoutOrNull(END_ALL_BOUND) {
            ending.forEach { session -> session.state.first { it.state == CallState.ENDED } }
        } ?: Timber.w("The calls didn't end within the sign-out's bound")
        // Nothing of the account's calls stays for the next one: no room, title or picture of theirs
        withContext(dispatcher) { mutableEnded.value = emptyMap() }
    }

    override fun session(id: String): CallSession? = live[id]?.session

    override fun ringIdOf(eventId: EventId): String? {
        val slots = mutableSlots.value
        return (listOfNotNull(slots.ringing) + slots.keptRings.map { it.call }).firstOrNull { it.ringEventId == eventId.value }?.id
    }

    // endregion

    // region Calls

    /** Not suspending, so nothing changes between a caller's latest-ask check and the register (one step on the calls' thread). */
    @Suppress("TooGenericExceptionCaught")
    private fun register(call: CallRef, opened: OpenedCall, media: CallMedia): CallStart {
        feed(SlotEvent.Register(call, activeCanBeHeld()))
        // A register the slots refused: another ring was answered since, or the call stopped meanwhile
        if (mutableSlots.value.active?.id != call.id) {
            opened.discard()
            service.drop(call.id)
            feed(SlotEvent.Ended(call.id))
            return CallStart.Gone
        }
        try {
            return follow(call, opened, media)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Handed over, then a step threw: the call is taken out of everything it was put in, and freed
            Timber.e("A call's register threw: %s", e.javaClass.simpleName)
            live.remove(call.id)
            mutableCalls.update { it - call.id }
            runCatchingExceptions { opened.session.hangUp() }
            opened.discard()
            service.drop(call.id)
            feed(SlotEvent.Stopping(call.id))
            feed(SlotEvent.Ended(call.id))
            return CallStart.Gone
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun follow(call: CallRef, opened: OpenedCall, media: CallMedia): CallStart {
        live[call.id] = opened
        val session = opened.session
        session.setSeen(isCallSeen)
        fun snapshot(state: CallSessionState) = CallSnapshot(
            id = call.id,
            sessionId = SessionId(call.sessionId),
            roomId = RoomId(call.roomId),
            title = opened.title,
            avatarUrl = opened.avatarUrl,
            media = media,
            scope = opened.scope,
            isRoomEncrypted = opened.isRoomEncrypted,
            state = state,
        )
        // In calls before this returns: the screen that asked for it finds it at once
        mutableCalls.update { it + (call.id to snapshot(session.state.value)) }
        service.follow(session, opened.title, scope)
        // Started before it is watched: a start that throws leaves no watcher to put the call back, or end it a second time
        session.start()
        scope.launch {
            var stopped = false
            val last = session.state.first { state ->
                mutableCalls.update { it + (call.id to snapshot(state)) }
                if (state.isOver && !stopped) {
                    stopped = true
                    feed(SlotEvent.Stopping(call.id))
                }
                state.state == CallState.ENDED
            }
            feed(SlotEvent.Ended(call.id))
            live.remove(call.id)
            // Kept for its screen before it leaves calls: an end and a teardown between two frames are still said
            if (!endsNotKept.remove(call.id)) keepEnd(snapshot(last))
            mutableCalls.update { it - call.id }
            runCatchingExceptions { opened.close() }
        }
        return CallStart.Started(call.id)
    }

    /** The newest [RECENT_ENDS] ends, the oldest let go first. */
    private fun keepEnd(snapshot: CallSnapshot) {
        mutableEnded.update { ended ->
            val kept = (ended - snapshot.id).entries.toList().takeLast(RECENT_ENDS - 1).associate { it.toPair() }
            kept + (snapshot.id to snapshot)
        }
    }

    /** A session that can't be opened is no call: the start says the room is gone. */
    private suspend fun openSession(id: String, sessionId: SessionId, roomId: RoomId, media: CallMedia, isAnswer: Boolean): OpenedCall? =
        runCatchingExceptions {
            // Bounded: a room that never opens doesn't keep the ring's screen waiting on its answer
            withTimeoutOrNull(OPEN_BOUND) { sessions.open(id, sessionId, roomId, media, isAnswer, scope) }
        }
            .onFailure { Timber.w("The call's session could not be opened: %s", it.javaClass.simpleName) }
            .getOrNull()

    /** An answer whose session never came: its slot is freed, its service let go, and its ring event forgotten. */
    private fun giveUp(call: CallRef) {
        service.drop(call.id)
        feed(SlotEvent.AnswerGivenUp(call.id))
        feed(SlotEvent.Ended(call.id))
    }

    // endregion

    // region The slots

    /** Runs on the calls' thread only. Never suspends: every effect that waits runs in its own coroutine. */
    private fun feed(event: SlotEvent): List<SlotEffect> {
        val (next, effects) = mutableSlots.value.reduce(event, clock.now()) { knownRoomCalls[it.id] }
        mutableSlots.value = next
        runAll(effects)
        isRingWaiting.value = next.isCallOn()
        updateRingingFlag()
        updateCurrentCall()
        updateServiceActive()
        updateWaitingTone()
        scheduleTick()
        forgetRingsNoLongerKnown()
        return effects
    }

    /**
     * The effects in order, except that a call resumed in the same step as another is held or ended (a swap, also one that
     * ends a call still ringing out) resumes only once the other's microphone is silent here, and only while it is still the
     * active call (W7 § 8.4).
     */
    private fun runAll(effects: List<SlotEffect>) {
        val resumes = effects.filterIsInstance<SlotEffect.Resume>()
        val stops = effects.filter { it is SlotEffect.Hold || it is SlotEffect.End }
        if (stops.isEmpty() || resumes.isEmpty()) return effects.forEach(::run)
        effects.filter { it !in stops && it !in resumes }.forEach(::run)
        val holding = effects.filterIsInstance<SlotEffect.Hold>().mapNotNull { live[it.id]?.session }
        val ending = effects.filterIsInstance<SlotEffect.End>()
        scope.launch {
            // An ended call is silent before it hangs up, a held one silent before the other resumes
            ending.forEach { end ->
                live[end.id]?.session?.silenceMicrophone()
                run(end)
            }
            holding.forEach { it.holdSilenced(HoldCause.OTHER_CALL) }
            resumes.filter { mutableSlots.value.active?.id == it.id }.forEach(::run)
        }
    }

    private fun run(effect: SlotEffect) {
        when (effect) {
            is SlotEffect.ShowRing -> showRing(effect.call, effect.remainingMs)
            is SlotEffect.ClearRing -> clearRing(effect.id)
            is SlotEffect.SendDecline -> effect.call.ringEventId?.let { event ->
                declines[effect.call.id] = sendDecline(SessionId(effect.call.sessionId), RoomId(effect.call.roomId), EventId(event))
            }
            is SlotEffect.Missed -> missed(effect.call, effect.duringCall)
            is SlotEffect.Hold -> live[effect.id]?.session?.hold(HoldCause.OTHER_CALL)
            is SlotEffect.Resume -> live[effect.id]?.session?.unhold(HoldCause.OTHER_CALL)
            // An answer without its session yet ends when its open returns (register refuses it)
            is SlotEffect.End -> live[effect.id]?.session?.hangUp()
        }
    }

    private fun showRing(call: CallRef, remainingMs: Long) {
        val ring = rings[call.id] ?: return
        val deadline = clock.now() + remainingMs
        wakeLock.acquire(remainingMs.milliseconds + RING_GRACE)
        ringJobs[call.id] = scope.launch {
            // Each part on its own: a notification that can't be drawn or a room that can't be read leaves the ring's timer running
            launch {
                // A waiting ring is the call screen's banner while that screen can show it, else its quiet notification; an
                // ordinary ring is its ringing notification. Which of the two it is is this class's one rule ([isRingWaiting]).
                // Only what is drawn counts: an ordinary ring drawn again would start its ringtone over, so the screen coming and
                // going under it (a call stopping) changes nothing
                combine(isRingWaiting, isCallScreenShown) { isWaiting, isShown -> isWaiting to (isWaiting && isShown) }
                    .distinctUntilChanged()
                    .collectLatest { (isWaiting, isShown) ->
                        coroutineScope {
                            // The banner's words need the room; the notification never waits for them
                            launch { if (isWaiting) showWaiting(call, ring) else hideWaiting(call.id) }
                            if (isWaiting && isShown) ringPresenter.clear(call.id) else drawRing(call, ring, isWaiting, deadline)
                        }
                    }
            }
            launch {
                delay(remainingMs)
                feed(SlotEvent.RingEnded(call.id, RingOver.TIMEOUT))
            }
            runCatchingExceptions { watchRoom(call, ring) }
                .onFailure { Timber.w("The ring's room is not watched: %s", it.javaClass.simpleName) }
        }
    }

    private suspend fun drawRing(call: CallRef, ring: IncomingRing, waiting: Boolean, deadline: Long) {
        val remainingMs = deadline - clock.now()
        if (remainingMs <= 0) return
        runCatchingExceptions { ringPresenter.show(call, ring, waiting, remainingMs, deadline) }
            .onFailure { Timber.e("The ring's notification could not be drawn: %s", it.javaClass.simpleName) }
    }

    /** The banner's words, as the ring's notification says them: the person for a DM, «Room — Person» for a group. */
    private suspend fun showWaiting(call: CallRef, ring: IncomingRing) {
        if (mutableWaitingRing.value?.id == call.id) return
        val isDm = runCatchingExceptions { rooms.isDm(ring.sessionId, ring.roomId) }.getOrNull() ?: false
        if (!ownsRing(call.id) || !isRingWaiting.value) return
        mutableWaitingRing.value = WaitingRing(
            id = call.id,
            title = ringTitle(isDm = isDm, roomName = ring.roomName, callerName = ring.senderName ?: ring.senderId.value),
            avatarUrl = ring.avatarUrl,
            isVideo = ring.isVideo,
        )
        updateWaitingTone()
    }

    private fun hideWaiting(id: String) {
        if (mutableWaitingRing.value?.id != id) return
        mutableWaitingRing.value = null
        updateWaitingTone()
    }

    /** The ring's room (§ 6.3 rows 3–4): declines on my other devices, the caller gone, an answer on another device. */
    private suspend fun watchRoom(call: CallRef, ring: IncomingRing) {
        var room: CallRoom? = null
        try {
            // Kept whatever happens to the ring meanwhile: a room opened for a ring that ended is closed below, never leaked
            withContext(NonCancellable) { room = rooms.open(ring.sessionId, ring.roomId) }
            val opened = room ?: return
            // The lookup took a while: a ring that ended meanwhile watches nothing
            if (!ownsRing(call.id)) return
            val me = UserId(ring.sessionId.value)
            coroutineScope {
                launch {
                    runCatchingExceptions {
                        opened.declines(ring.eventId).filter { it == me }.first()
                        feed(SlotEvent.RingEnded(call.id, RingOver.DECLINED_ELSEWHERE))
                    }.onFailure { Timber.w("Declines on other devices are not watched: %s", it.javaClass.simpleName) }
                }
                opened.calls
                    .map { it.hasCall to it.isOtherDeviceOfMineIn }
                    .distinctUntilChanged()
                    // Nothing counts until the room's call was seen once: a room not synced yet reads (false, …) first
                    .dropWhile { !it.first }
                    .collect { (hasCall, isOtherDeviceOfMineIn) ->
                        knownRoomCalls[call.id] = hasCall
                        when {
                            !hasCall -> feed(SlotEvent.RingEnded(call.id, RingOver.CALLER_GONE))
                            // Only another device of mine answers elsewhere; this device's own membership, still there after its
                            // call, never does, nor does a read that failed
                            isOtherDeviceOfMineIn == true -> feed(SlotEvent.RingEnded(call.id, RingOver.ANSWERED_ELSEWHERE))
                        }
                    }
            }
        } finally {
            room?.close()
        }
    }

    private fun clearRing(id: String) {
        ringJobs.remove(id)?.cancel()
        knownRoomCalls.remove(id)
        ringPresenter.clear(id)
        if (mutableWaitingRing.value?.id == id) mutableWaitingRing.value = null
    }

    private fun missed(call: CallRef, duringCall: Boolean) {
        val event = call.ringEventId ?: return
        appScope.launch {
            runCatchingExceptions { missedCalls.addMissedCallNotification(SessionId(call.sessionId), RoomId(call.roomId), EventId(event), duringCall) }
                .onFailure { Timber.w("The missed call could not be posted: %s", it.javaClass.simpleName) }
        }
    }

    private fun sendDecline(sessionId: SessionId, roomId: RoomId, eventId: EventId): Deferred<Boolean> = appScope.async {
        // Once more after a moment, inside a receiver's window: a network blip shouldn't leave the caller ringing
        val sent = withTimeoutOrNull(DECLINE_BUDGET) {
            rooms.decline(sessionId, roomId, eventId) || run {
                delay(DECLINE_RETRY)
                rooms.decline(sessionId, roomId, eventId)
            }
        } == true
        if (!sent) {
            Timber.w("The ring couldn't be declined in time; handing it to a job")
            runCatchingExceptions { declineWork.enqueue(sessionId, roomId, eventId) }
        }
        sent
    }

    /** `hasRingingCall` and the wake lock follow the showing ring, and nothing else writes them (§ 6.3 row 6). */
    private fun updateRingingFlag() {
        val ringing = mutableSlots.value.ringing != null
        if (ringing == holdsRingingFlag) return
        holdsRingingFlag = ringing
        appForegroundStateService.updateHasRingingCall(ringing)
        if (!ringing) wakeLock.release()
    }

    /** The room's call button knows the active call's room (`RoomCallStatePresenter`, through `CurrentCallTracker`). */
    private fun updateCurrentCall() {
        val slots = mutableSlots.value
        val room = slots.active?.takeUnless { it.id in slots.ending }?.let { RoomId(it.roomId) }
        val held = slots.held?.takeUnless { it.id in slots.ending }?.let { RoomId(it.roomId) }
        val call = room?.let { CurrentCall.RoomCall(it, heldRoomId = held) }
        if (call == currentCall) return
        currentCall = call
        if (call == null) currentCallTracker.onCallEnded() else currentCallTracker.onCallStarted(call)
    }

    /** The ongoing notification shows the active call: after a swap, the other one (K1–K3 § 6.4). */
    private fun updateServiceActive() {
        val active = mutableSlots.value.active?.takeUnless { it.id in mutableSlots.value.ending }?.id
        if (active == serviceActive) return
        serviceActive = active
        if (active != null) service.activate(active)
    }

    /** The waiting tone plays while a waiting ring shows, over the call's own tones (W7 § 8.4). */
    private fun updateWaitingTone() {
        val shouldPlay = mutableWaitingRing.value != null && isRingWaiting.value
        if (shouldPlay == isWaitingTonePlaying) return
        isWaitingTonePlaying = shouldPlay
        if (shouldPlay) waitingTone.play(CallTone.WAITING) else waitingTone.stop()
    }

    /** A kept ring whose time ends is a missed call then, not when its call ends (ANDROID-PLAN K3). */
    private fun scheduleTick() {
        tick?.cancel()
        val at = mutableSlots.value.nextKeptRingExpiryMs ?: return
        tick = scope.launch {
            delay((at - clock.now()).coerceAtLeast(0))
            tick = null
            feed(SlotEvent.Tick)
            forgetRingsNoLongerKnown()
        }
    }

    /** A call of ours is on or being answered: a ring now waits behind it. */
    private fun Slots.isCallOn(): Boolean = accepted != null || listOfNotNull(active, held).any { it.id !in ending }

    private fun ownsRing(id: String): Boolean = mutableSlots.value.let { s -> s.ringing?.id == id }

    private fun forgetRingsNoLongerKnown() {
        val slots = mutableSlots.value
        val known = listOfNotNull(slots.ringing, slots.accepted, slots.active, slots.held).map { it.id } + slots.keptRings.map { it.call.id }
        rings.keys.retainAll(known.toSet())
    }

    private fun Slots.knows(eventId: EventId): Boolean = eventId.value in endingRingEventIds.values ||
        listOfNotNull(ringing, accepted, active, held).any { it.ringEventId == eventId.value } ||
        keptRings.any { it.call.ringEventId == eventId.value }

    private fun newId() = UUID.randomUUID().toString()

    // endregion

    companion object {
        /** The notification's own timeout, a backstop for a process that died, comes this long after the ring's end. */
        val RING_GRACE = 5.seconds

        /** How many starts' outcomes are kept for screens recreated meanwhile. */
        const val RECENT_STARTS = 8

        /** How many ended calls stay readable for their screens ([CallRegistry.ended]). */
        const val RECENT_ENDS = 8

        /** How long a call's room and session may take to open. */
        val OPEN_BOUND = 20.seconds

        /** How long a sign-out waits for the calls' teardown. */
        val END_ALL_BOUND = 10.seconds

        /** Restoring the session and both tries, inside a receiver's 10 s (§ 6.3 row 5). */
        val DECLINE_BUDGET = 8.seconds
        val DECLINE_RETRY = 2.seconds
    }
}

/** The foreground service as the registry drives it (K1–K3 § 6.5); a seam over [io.element.android.features.spiralcall.impl.service.CallForeground]. */
interface CallService {
    /** The app's task was swiped away: every call hangs up (W7 § 10.4). */
    val taskRemoved: kotlinx.coroutines.flow.Flow<Unit>

    /** From a visible activity, before the session starts. False: Android refused it, nothing may join. */
    fun start(callId: String, title: String): Boolean

    /** Keeps the session's call in the service until its teardown is over. */
    fun follow(session: CallSession, title: String, scope: CoroutineScope): Job

    /** [callId] is the active call now: the notification shows it, and its Hang up and Mute act on it. */
    fun activate(callId: String)

    /** A started call that never got its session. */
    fun drop(callId: String)
}
