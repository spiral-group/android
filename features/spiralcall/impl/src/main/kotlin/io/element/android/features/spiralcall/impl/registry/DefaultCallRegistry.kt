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
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.HoldCause
import io.element.android.features.spiralcall.core.MAX_RING_MS
import io.element.android.features.spiralcall.core.RingOver
import io.element.android.features.spiralcall.core.SlotEffect
import io.element.android.features.spiralcall.core.SlotEvent
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.isAgent
import io.element.android.features.spiralcall.core.nextKeptRingExpiryMs
import io.element.android.features.spiralcall.core.reduce
import io.element.android.features.spiralcall.core.ringRemainingMs
import io.element.android.features.spiralcall.core.ringTitle
import io.element.android.features.spiralcall.core.telecomSteps
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.audio.CallTonePlayer
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.telecom.CallLogKind
import io.element.android.features.spiralcall.impl.telecom.CallSubject
import io.element.android.features.spiralcall.impl.telecom.CallTelecom
import io.element.android.features.spiralcall.impl.telecom.TelecomActions
import io.element.android.features.spiralcall.impl.telecom.TelecomCallAttributes
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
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
 * cancelled with it; a ring's room is watched only while the ring still owns its slot, and until its call is seen Rust's ring
 * state says whether the call is over already (1.0.5); only another device of mine in the room's call is an answer elsewhere;
 * `hasRingingCall` is this class's alone. A decline goes out directly and is tried again while its ring still matters ([CallDeclines]).
 * Android's Telecom follows every step of the slots ([CallTelecom], Android 1.0.1 T1), and what it asks comes back as commands.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<CallRegistry>())
@Suppress("LargeClass") // The calls' one owner of slots, sessions, screens and ends, on one thread: split, each part would need them all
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
    private val declines: CallDeclines,
    private val currentCallTracker: CurrentCallTracker,
    /** The waiting tone's own player, over whatever tone the call plays (W7 § 8.4). */
    private val waitingTone: CallTonePlayer,
    sessionObserver: SessionObserver,
    /** Android's Telecom: a headset's button, a car, a watch, a phone call that holds ours (T1). */
    private val telecom: CallTelecom,
    /** The rings spent here, kept past the process's death: the slots' own list goes with it. */
    private val spentRings: SpentRings,
    /** The phone at the ear in a call: the screen off ([isCallAtEar]). */
    private val earScreen: EarScreen,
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

    /** When each of those rings' own time ends, on [clock]: its decline is tried again only until then. */
    private val ringDeadlines = mutableMapOf<String, Long>()

    /** Each showing ring's notification, timer and watchers, cancelled together by its [SlotEffect.ClearRing]. */
    private val ringJobs = mutableMapOf<String, Job>()

    /** The answers and starts under way, by ring id and by room: a second ask joins the first. */
    private val answers = mutableMapOf<String, Deferred<CallStart>>()
    private val starts = mutableMapOf<Pair<String, String>, Starting>()

    /** The calls of [starts] that nobody gave up, for [endedByStart]: a start's call takes its slot only once its room opened. */
    private val opening = MutableStateFlow<List<CallRef>>(emptyList())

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
    private val declineSends = mutableMapOf<String, Deferred<Boolean>>()

    // Written on the calls' thread; read by a screen's controls too
    private val live = ConcurrentHashMap<String, OpenedCall>()

    /**
     * Whether a showing ring's call was live when Rust was last asked, by ring id; none where it can't tell: cleared with the ring, so a value of
     * an earlier ring in the same room never answers for a later one.
     */
    private val knownRoomCalls = mutableMapOf<String, Boolean>()

    /**
     * The accounts each ring came to, by its event, until the ring is spent: the slots keep only the events, and one event can ring
     * two accounts of this phone in the same room. Bounded, as a ring the slots drop unspent (one for the active call's room) never
     * leaves it otherwise.
     */
    private val ringSessions = object : LinkedHashMap<String, MutableSet<SessionId>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableSet<SessionId>>?) = size > RECENT_RING_SESSIONS
    }

    /** The writes of [spentRings], one at a time in the order they were asked: a sign-out's forget comes after the spends before it. */
    private val spentRingWrites = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private var currentCall: CurrentCall.RoomCall? = null
    private var tick: Job? = null
    private var holdsRingingFlag = false

    init {
        telecom.bind(TelecomCommands())
        sessionObserver.addListener(object : SessionListener {
            override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
                endAll()
                // Signed out or removed: its refused calls' notifications go with it (D9)
                service.clearEnds(SessionId(userId))
                spentRingWrites.trySend { spentRings.forget(SessionId(userId)) }
            }
        })
        scope.launch { service.taskRemoved.collect { endAll() } }
        scope.launch {
            combine(mutableSlots, mutableCalls, audio.routes, audio.isPhoneCallActive, ::isCallAtEar).distinctUntilChanged().collect { isAtEar ->
                if (isAtEar) earScreen.watch() else earScreen.stop()
            }
        }
        appScope.launch {
            for (write in spentRingWrites) {
                runCatchingExceptions { write() }.onFailure { Timber.w("The spent rings couldn't be written: %s", it.javaClass.simpleName) }
            }
        }
    }

    // region Commands

    override fun ring(ring: IncomingRing) {
        scope.launch {
            // A ring without its server time can't be read against its call's state (1.0.5): malformed, refused
            if (ring.timestamp <= 0) return@launch Timber.w("A ring without its server time was refused")
            // Any ring of the room: an older ring's decline is no longer tried once its room rang again
            declines.noteRing(ring.sessionId, ring.roomId, ring.timestamp)
            // A ring handed over as its account signed out: nothing rings (A13 § 9). A store that can't be read isn't a sign-out
            if (!runCatchingExceptions { rooms.isSignedIn(ring.sessionId) }.getOrDefault(true)) return@launch
            // A push of a ring spent here before this process (1.0.5): nothing, as the slots make it within one process. Spent rings
            // that can't be read keep nothing from ringing
            if (runCatchingExceptions { spentRings.isSpent(ring.sessionId, ring.eventId) }.getOrDefault(false)) {
                return@launch Timber.i("A ring spent before this process was pushed again")
            }
            ringSessions.getOrPut(ring.eventId.value) { mutableSetOf() } += ring.sessionId
            val call = CallRef(newId(), ring.sessionId.value, ring.roomId.value, ring.eventId.value)
            val remainingMs = ringRemainingMs(ring.timestamp, ring.expirationTimestamp)
            rings[call.id] = ring
            ringDeadlines[call.id] = clock.now() + remainingMs
            feed(SlotEvent.Ring(call, remainingMs))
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
        // Another call in the room: the notification of its refused call has had its say (D9)
        service.clearEnd(sessionId, roomId)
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
                    updateOpening()
                }
            }
            starts[room] = new
        }
        updateOpening()
        startOutcomes[id] = starting
        starting.outcome
    }.await()

    override fun endedByStart(sessionId: SessionId, roomId: RoomId): List<String> {
        if (audio.isPhoneCallActive.value) return emptyList()
        val slots = mutableSlots.value
        val calls = mutableCalls.value
        val inSlots = listOfNotNull(slots.active, slots.held, slots.accepted).filter { it.id !in slots.ending && calls[it.id]?.state?.isOver != true }
        val on = inSlots + opening.value
        val isReturn = on.any { it.sessionId == sessionId.value && it.roomId == roomId.value }
        return if (isReturn) emptyList() else on.map { it.id }.distinct()
    }

    override fun followEndedByStart(sessionId: SessionId, roomId: RoomId): Flow<List<String>> =
        combine(mutableSlots, mutableCalls, opening, audio.isPhoneCallActive) { _, _, _, _ -> endedByStart(sessionId, roomId) }.distinctUntilChanged()

    /** After every change of [starts], or of whether one is given up. */
    private fun updateOpening() {
        opening.value = starts.filterValues { !it.isGivenUp }.map { (room, starting) -> CallRef(starting.id, room.first, room.second) }
    }

    override suspend fun startOutcome(id: String): CallStart? = withContext(dispatcher) { startOutcomes[id] }?.outcome?.await()

    override fun abandonStart(id: String) {
        scope.launch {
            val starting = startOutcomes[id] ?: return@launch
            if (starting.result == null) {
                starting.isGivenUp = true
                updateOpening()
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

    /** Whether [ring]'s room is a DM; null when it can't say, or not within [DESCRIBE_BOUND]. */
    private suspend fun isDm(ring: IncomingRing): Boolean? =
        runCatchingExceptions { withTimeoutOrNull(DESCRIBE_BOUND) { rooms.isDm(ring.sessionId, ring.roomId) } }.getOrNull()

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
        // A call answered in the room: the notification of its refused call has had its say (D9)
        service.clearEnd(ring.sessionId, ring.roomId)
        val isDm = isDm(ring) ?: false
        // The lookup suspended: a ring that ended meanwhile is answered by nothing, and asks for nothing
        if (mutableSlots.value.ringing?.id != id) return CallStart.Gone
        val title = ringTitle(isDm = isDm, roomName = ring.roomName, callerName = ring.senderName ?: ring.senderId.value)
        // The service first, from the visible activity; refused, the ring goes on so another device can answer (§ 6.5)
        if (!service.start(id, title)) return CallStart.ServiceRefused
        // The caller gone as Rust last said: read before the answer clears the ring and what it knew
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
                    declineSends.remove(id)
                }
                // The process died while it rang (§ 6.3 row 5): the intent's ring is declined, unless it became a call here. Its own
                // time isn't known here any more: it is tried again for as long as any ring rings
                ring != null && !slots.knows(ring.eventId) -> {
                    ringPresenter.clearAny()
                    keepSpent(ring.sessionId, listOf(ring.eventId))
                    sendDecline(DeclineRequest(ring.sessionId, ring.roomId, ring.eventId, ring.timestamp, clock.now() + MAX_RING_MS, ring.senderId))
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
            val slots = mutableSlots.value
            if (slots.ringing?.id == id) {
                feed(SlotEvent.RingEnded(id, RingOver.TIMEOUT))
            } else if (ring != null && !slots.knows(ring.eventId)) {
                // The ring of a process that died: over, so spent as the slots would have spent it
                keepSpent(ring.sessionId, listOf(ring.eventId))
            }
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
            // Without its time: the server's isn't known, and this phone's could pass for one long deleted
            val ringing = launch { telecom.rang(call.id, SpiralCallQuery(session.ring.filterNotNull().first(), rangMillis = null)) }
            val last = session.state.first { state ->
                mutableCalls.update { it + (call.id to snapshot(state)) }
                // Telecom dials an outgoing call until it connects
                if (state.state == CallState.CONNECTED) telecom.connected(call.id)
                if (state.isOver && !stopped) {
                    stopped = true
                    feed(SlotEvent.Stopping(call.id))
                }
                state.state == CallState.ENDED
            }
            ringing.cancel()
            // An end that waits for the person and no screen shows (minimised; a parked call's never): the screen opens on it, once kept;
            // with the app in the background, where Android opens no screen, a notification says it instead (D9)
            val waitsForThePerson = mutableSlots.value.held?.id != call.id && last.waitsForThePerson()
            val notifiesEnd = waitsForThePerson && !appForegroundStateService.isInForeground.value
            val showsEnd = waitsForThePerson && !isEndSeen()
            feed(SlotEvent.Ended(call.id))
            live.remove(call.id)
            // Kept for its screen before it leaves calls: an end and a teardown between two frames are still said
            val isKept = !endsNotKept.remove(call.id)
            if (isKept) keepEnd(snapshot(last))
            // An end sign-out let go has nothing to show
            if (isKept && showsEnd) service.showEnd(call.id)
            if (isKept && notifiesEnd) {
                val ended = snapshot(last)
                scope.launch { service.notifyEnd(ended) }
            }
            mutableCalls.update { it - call.id }
            runCatchingExceptions { opened.close() }
        }
        return CallStart.Started(call.id)
    }

    /** An end is seen on a call screen in front, or can't be shown at all from the app in the background. */
    private fun isEndSeen() = synchronized(this) { startedScreens > 0 } && !mutableIsCallScreenInWindow.value || !appForegroundStateService.isInForeground.value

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
        val before = mutableSlots.value
        val (next, effects) = before.reduce(event, clock.now()) { knownRoomCalls[it.id] }
        mutableSlots.value = next
        keepSpentRings(next)
        runAll(effects)
        // Telecom follows the slots; a call's end there is its session's ([CallSessionState.end]), read before the call leaves calls
        telecom.update(telecomSteps(event, before, next, effects) { mutableCalls.value[it]?.state?.end }, next)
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
            is SlotEffect.SendDecline -> declineRequest(effect.call)?.let { request -> declineSends[effect.call.id] = sendDecline(request) }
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
        val isDm = isDm(ring) ?: false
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
                val facts = SpiralRtcRing(ring.senderId, ring.timestamp, ring.eventId)
                // Rust is asked at every update of the room the SDK sends (a tick is null here): the caller hangs up while their assistant
                // stays, and only Rust tells that call from a live one. A newer update cancels a read under way: its answer would be
                // older than the room's
                merge(opened.otherDeviceOfMineIn, opened.updates.map { null }).collectLatest { isOtherDeviceOfMineIn ->
                    // Only another device of mine answers elsewhere; this device's own membership, still there after its call, never does,
                    // nor does a read that failed
                    if (isOtherDeviceOfMineIn == true) {
                        feed(SlotEvent.RingEnded(call.id, RingOver.ANSWERED_ELSEWHERE))
                    } else {
                        endIfOver(call, opened, facts)
                    }
                }
            }
        } finally {
            room?.close()
        }
    }

    /**
     * Ends ring [call] as its caller's when Rust says its call is over: nobody but an assistant is in it, and the caller left the call or
     * the room at or after the ring (`Room::spiral_ring_state`, both apps' one rule). Not synced yet, live, or a state that can't be read:
     * it rings on, until its time.
     */
    private suspend fun endIfOver(call: CallRef, room: CallRoom, facts: SpiralRtcRing) {
        val state = room.ringState(facts)
            .onFailure { Timber.w("The ring's state couldn't be read: %s", it.javaClass.simpleName) }
            .getOrNull()
        // The read suspended: a ring answered, replaced or ended meanwhile is left alone
        if (!ownsRing(call.id)) return
        when (state) {
            SpiralRingState.LIVE -> knownRoomCalls[call.id] = true
            SpiralRingState.ENDED -> knownRoomCalls[call.id] = false
            SpiralRingState.NOT_SYNCED_YET, null -> knownRoomCalls.remove(call.id)
        }
        if (state != SpiralRingState.ENDED) return
        Timber.i("The ring's caller left its call or the room after ringing")
        feed(SlotEvent.RingEnded(call.id, RingOver.CALLER_GONE))
    }

    /**
     * The spent rings whose accounts aren't written yet are kept past the process's death, under every account they came to: one this
     * step spent, and one spent before whose push came to another account of this phone since.
     */
    private fun keepSpentRings(slots: Slots) {
        slots.spentRingEventIds
            .flatMap { eventId -> ringSessions.remove(eventId).orEmpty().map { it to EventId(eventId) } }
            .groupBy({ it.first }, { it.second })
            .forEach { (sessionId, eventIds) -> keepSpent(sessionId, eventIds) }
    }

    /** Kept only while the account is signed in: a call ending after its sign-out leaves nothing of the account behind. */
    private fun keepSpent(sessionId: SessionId, eventIds: List<EventId>) {
        spentRingWrites.trySend {
            if (runCatchingExceptions { rooms.isSignedIn(sessionId) }.getOrDefault(true)) spentRings.spend(sessionId, eventIds)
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

    /**
     * [call]'s decline, with its ring's server time, caller and the end of its own time; null for a call that was no ring. A ring whose
     * push isn't known any more (server time 0) is still declined once and never tried again ([CallDeclines]); its job makes that try
     * when the one here was cut at the budget.
     */
    private fun declineRequest(call: CallRef): DeclineRequest? {
        val event = call.ringEventId ?: return null
        val deadline = ringDeadlines[call.id] ?: clock.now() + MAX_RING_MS
        val ring = rings[call.id]
        return DeclineRequest(SessionId(call.sessionId), RoomId(call.roomId), EventId(event), ring?.timestamp ?: 0, deadline, ring?.senderId)
    }

    /**
     * Sends [request]'s decline, tried again while its ring still matters ([CallDeclines]). One still trying after a receiver's
     * [DECLINE_BUDGET] goes on in a job, within the same window: the process may not outlive the receiver. True once it went out.
     */
    private fun sendDecline(request: DeclineRequest): Deferred<Boolean> = appScope.async {
        val end = withTimeoutOrNull(DECLINE_BUDGET) { declines.send(request) }
        if (end == null) {
            Timber.w("The ring's decline is still being tried; handing it to a job")
            runCatchingExceptions { declineWork.enqueue(request) }
        }
        end == DeclineEnd.SENT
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
        ringDeadlines.keys.retainAll(known.toSet())
    }

    private fun Slots.knows(eventId: EventId): Boolean = eventId.value in endingRingEventIds.values ||
        listOfNotNull(ringing, accepted, active, held).any { it.ringEventId == eventId.value } ||
        keptRings.any { it.call.ringEventId == eventId.value }

    private fun newId() = UUID.randomUUID().toString()

    // endregion

    // region Telecom's commands

    /** What Telecom asks (a headset, a car, a watch, Telecom's own rules): the same commands as the screen's, on the calls' thread. */
    private inner class TelecomCommands : TelecomActions {
        override suspend fun describe(id: String, isIncoming: Boolean): TelecomCallAttributes? = withContext(dispatcher) {
            if (isIncoming) {
                val ring = rings[id] ?: return@withContext null
                val isDm = isDm(ring)
                val title = ringTitle(isDm = isDm ?: false, roomName = ring.roomName, callerName = ring.senderName ?: ring.senderId.value)
                val kind = when (isDm) {
                    null -> CallLogKind.UNKNOWN
                    false -> CallLogKind.GROUP
                    true -> if (isAgent(ring.senderId.value, ring.sessionId.value)) CallLogKind.ASSISTANT else CallLogKind.DIRECT
                }
                val peer = ring.senderId.takeIf { kind == CallLogKind.DIRECT || kind == CallLogKind.ASSISTANT }
                TelecomCallAttributes(
                    title = title,
                    isIncoming = true,
                    isVideo = ring.isVideo,
                    subject = CallSubject(ring.sessionId, ring.roomId, peer, kind),
                    ring = SpiralCallQuery(ring.eventId, rangMillis = ring.timestamp),
                )
            } else {
                mutableCalls.value[id]?.let { call ->
                    val kind = when (call.scope) {
                        CallScope.DIRECT -> CallLogKind.DIRECT
                        CallScope.ASSISTANT -> CallLogKind.ASSISTANT
                        CallScope.GROUP -> CallLogKind.GROUP
                    }
                    val peer = live[id]?.peer.takeIf { kind != CallLogKind.GROUP }
                    TelecomCallAttributes(
                        title = call.title,
                        isIncoming = false,
                        isVideo = call.media == CallMedia.VIDEO,
                        subject = CallSubject(call.sessionId, call.roomId, peer, kind),
                    )
                }
            }
        }

        /** True once the slots took the answer, within Telecom's 5 s; the answer itself runs on, as one from the screen does. */
        override suspend fun answer(id: String): Boolean {
            val answering = scope.async { this@DefaultCallRegistry.answer(id) }
            return withTimeoutOrNull(ANSWER_TAKEN_BOUND) {
                merge(
                    slots.filter { it.accepted?.id == id || it.active?.id == id }.map { true },
                    flow { emit(answering.await() is CallStart.Started) },
                ).first()
            } ?: false
        }

        override fun ended(id: String, isRejected: Boolean) {
            scope.launch {
                val slots = mutableSlots.value
                if (slots.ringing?.id == id) {
                    // A headset's or a watch's reject is the person's decline; Telecom's own end of a ring is a missed call
                    feed(SlotEvent.RingEnded(id, if (isRejected) RingOver.DECLINED_HERE else RingOver.TIMEOUT))
                    declineSends.remove(id)
                } else {
                    live[id]?.session?.hangUp()
                }
            }
        }

        override fun resume(id: String) {
            scope.launch { if (mutableSlots.value.held?.id == id) feed(SlotEvent.Swap(activeCanBeHeld())) }
        }
    }

    // endregion

    companion object {
        /** The notification's own timeout, a backstop for a process that died, comes this long after the ring's end. */
        val RING_GRACE = 5.seconds

        /** How many starts' outcomes are kept for screens recreated meanwhile. */
        const val RECENT_STARTS = 8

        /** Rings whose account is known until they are spent: more than the slots ever hold unspent. */
        const val RECENT_RING_SESSIONS = 64

        /** How many ended calls stay readable for their screens ([CallRegistry.ended]). */
        const val RECENT_ENDS = 8

        /** How long a call's room and session may take to open. */
        val OPEN_BOUND = 20.seconds

        /** How long a sign-out waits for the calls' teardown. */
        val END_ALL_BOUND = 10.seconds

        /** How long a decline is tried here, inside a receiver's 10 s (§ 6.3 row 5), before a job goes on with it. */
        val DECLINE_BUDGET = 8.seconds

        /** How long Telecom's answer waits for the slots to take it: Telecom tears a call down after 5 s (T1, § 2). */
        val ANSWER_TAKEN_BOUND = 4.seconds

        /** How long a ring's room may take to say whether it is a DM, for its title: one not synced yet waits for the whole room list. */
        val DESCRIBE_BOUND = 2.seconds
    }
}

/** The foreground service as the registry drives it (K1–K3 § 6.5); a seam over [io.element.android.features.spiralcall.impl.service.CallForeground]. */
interface CallService {
    /** The app's card was swiped away: every call hangs up (W7 § 10.4). */
    val taskRemoved: kotlinx.coroutines.flow.Flow<Unit>

    /** From a visible activity, before the session starts. False: Android refused it, nothing may join. */
    fun start(callId: String, title: String): Boolean

    /** Keeps the session's call in the service until its teardown is over. */
    fun follow(session: CallSession, title: String, scope: CoroutineScope): Job

    /** [callId] is the active call now: the notification shows it, and its Hang up and Mute act on it. */
    fun activate(callId: String)

    /** A started call that never got its session. */
    fun drop(callId: String)

    /**
     * The call screen opens on call [callId]'s end, which waits for the person (a refused ring) while no screen shows it. Asked only
     * with the app in front: Android starts no screen from the background.
     */
    fun showEnd(callId: String)

    /**
     * Call [call]'s end waits for the person, as [showEnd]'s does, but the app is in the background, where Android starts no screen: a
     * notification says it, and its tap opens the screen on that end (D9). Nothing without the permission to notify.
     */
    suspend fun notifyEnd(call: CallSnapshot)

    /** The person starts or answers another call in room [roomId]: the notification of a refused call there, if any, goes. */
    fun clearEnd(sessionId: SessionId, roomId: RoomId)

    /** Account [sessionId] was signed out or removed: every notification of its refused calls goes. */
    fun clearEnds(sessionId: SessionId)
}

/**
 * A ring that couldn't be placed waits for the person (iOS 1.0.5): its alert says whom it was refused over and offers the way on, or
 * says the keys weren't shared. Minimised to the bar, or in the floating window, the screen can't show it and the call would end
 * silently, so the registry opens the screen on that end ([CallService.showEnd]); Android starts no screen from the background, where a
 * notification says it instead ([CallService.notifyEnd], D9). A parked call's end isn't shown: it would cover the live call, and that
 * call is over anyway.
 */
internal fun CallSessionState.waitsForThePerson(): Boolean = when (end) {
    CallEnd.Failed(CallFailure.RING_REFUSED) -> ringRefusal != null
    CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED) -> true
    else -> false
}
