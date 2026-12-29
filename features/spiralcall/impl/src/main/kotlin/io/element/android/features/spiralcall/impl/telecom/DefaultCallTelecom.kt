/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.features.spiralcall.impl.registry.CallDispatcher
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [CallTelecom] over Core-Telecom (T1, § 2). Each call the slots show or start is added to Telecom under its registry id; the
 * steps of the slots ([update]) are run on it in order, and what Telecom asks comes back to the registry through
 * [TelecomActions]. Telecom's own rules, as the T0 record found them on API 37, are answered here:
 *
 * - Making a call of ours active while another is active makes Telecom hold that one (`onSetInactive`; a ring alone holds
 *   nothing), and nothing resumes it when the new one ends. Such a hold is no phone call's: our call is made active again once
 *   the registry still has it active and no other call of ours is being answered or is active ([reconcile]). A refused resume
 *   is asked again ([RESUME_RETRY]).
 * - A hold while no other call of ours is active or being made active is another app's or a phone call's: it holds our calls
 *   through the call audio's phone-call hold ([TelecomAudioListener.onSystemHold]), until Telecom resumes ours or the audio mode
 *   says that call is over.
 * - A call Telecom won't take, or won't answer or make active, is the app's own, as before T1
 *   ([TelecomAudioListener.onTelecomLost]). Calls are added one at a time: Telecom refuses a call while another is being added.
 *   An add Telecom never answers isn't waited for here: Core-Telecom 1.1.0 gives up on it after 5 s (`CallsManager.ADD_CALL_TIMEOUT`,
 *   `CallException.ERROR_OPERATION_TIMED_OUT`), which hands the call back and lets the next one be added.
 *
 * Its state is the calls' thread's, apart from [holds].
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultCallTelecom(
    @AppCoroutineScope appScope: CoroutineScope,
    callDispatcher: CallDispatcher,
    private val platform: TelecomPlatform,
    /** The system's call log: each call's row, and its redial kept once Telecom took it (T3). */
    private val callLog: TelecomCallLog,
) : CallTelecom {
    private val dispatcher = callDispatcher.get()
    private val scope = CoroutineScope(
        appScope.coroutineContext + dispatcher +
            CoroutineExceptionHandler { _, e -> Timber.e("A step of the calls' Telecom threw: %s", e.javaClass.simpleName) },
    )

    private val isRegistered by lazy { platform.register() }
    private var actions: TelecomActions? = null

    @Volatile private var listener: TelecomAudioListener? = null

    /** The calls Telecom has or is taking, by registry id. Written on the calls' thread; [holds] reads it from any. */
    private val calls = ConcurrentHashMap<String, TelecomCall>()

    /** The registry's slots after its last step. */
    private var slots = Slots()

    /** Telecom held our calls for a call that isn't ours: a phone call, another app's. */
    private var isSystemHold = false

    /** One `addCall` at a time, until Telecom took the call or refused it (T1 review: code 5 while another is being added). */
    private val adding = Mutex()

    private enum class State { ADDING, RINGING, DIALING, ACTIVE, INACTIVE }

    private sealed interface Command {
        data class Step(val step: TelecomStep) : Command
        data object Connected : Command
        data class Endpoint(val key: String) : Command
        data object ResumeIfHeldByTelecom : Command
    }

    private inner class TelecomCall(val id: String, val isIncoming: Boolean) {
        val commands = Channel<Command>(Channel.UNLIMITED)
        var control: TelecomControl? = null
        var state = State.ADDING
        var isVideo = false

        /** Its ring, once the room has it; and Telecom's UUID, once its row is in the system's log. */
        var ring: SpiralCallQuery? = null
        var loggedAs: String? = null

        /** Telecom asked for the answer (a headset, a car): Telecom has it answered already. */
        var isAnsweredByTelecom = false

        /** Telecom ended it, or we asked it to: nothing more is asked of it. */
        var isOver = false

        /** The registry held it ([TelecomStep.Hold]): only the registry resumes it. */
        var isHeldByRegistry = false

        /** Telecom held it on its own (`onSetInactive`): made active again when [shouldResume] says so. */
        var isHeldByTelecom = false

        /** Telecom refused to make it active again: asked again after [RESUME_RETRY], or at Telecom's or the audio's next word. */
        var isResumeWaiting = false
        var resumeTries = 0

        /** We are asking Telecom to answer it or make it active: Telecom holding another call of ours meanwhile is for this one. */
        var isActivating = false

        /** Telecom never took it: its audio is the app's own. */
        var isNeverTaken = false

        /** The registry ended it: Telecom lets it go, or is asked to. */
        var isLeaving = false

        /** Telecom refused to end it: asked again with the call's own end, if a new call took its place before that. */
        var isEndRefused = false

        /** The registry ended it before Telecom was told of it (a ring over while its row was made): it is never added. */
        var isEndedBeforeAdding = false

        /** We are asking Telecom to hold it: an `onSetInactive` meanwhile is ours. */
        var isAskingInactive = false
        var consumer: Job? = null

        /** [run]: Telecom's hold on the call, from its add until Telecom is done with it, or we let it go ([endStaleCopy]). */
        var job: Job? = null
    }

    /**
     * Calls handed back whose end Telecom refused twice ([handBack]), by registry id: Telecom's copy is still there, and its end is
     * asked once more when the registry ends the call. Calls' thread only.
     */
    private val staleCopies = HashMap<String, TelecomCall>()

    override fun bind(actions: TelecomActions) {
        this.actions = actions
    }

    override fun setAudioListener(listener: TelecomAudioListener) {
        this.listener = listener
    }

    override fun holds(id: String): Boolean = calls.containsKey(id)

    override fun update(steps: List<TelecomStep>, slots: Slots) {
        this.slots = slots
        for (step in steps) {
            when (step) {
                is TelecomStep.AddIncoming -> add(step.id, isIncoming = true)
                is TelecomStep.AddOutgoing -> add(step.id, isIncoming = false)
                is TelecomStep.Disconnect -> calls[step.id]?.let { call ->
                    call.isLeaving = true
                    if (call.control == null) call.isEndedBeforeAdding = true
                    call.commands.trySend(Command.Step(step))
                } ?: staleCopies.remove(step.id)?.let { endStaleCopy(it, step.end) }
                else -> calls[step.id]?.commands?.trySend(Command.Step(step))
            }
        }
        reconcile()
    }

    override fun connected(id: String) {
        calls[id]?.commands?.trySend(Command.Connected)
    }

    override fun rang(id: String, ring: SpiralCallQuery) {
        val call = calls[id] ?: return
        call.ring = ring
        // Not logged yet: it is logged with it
        call.loggedAs?.let { callId -> scope.launch { callLog.rang(callId, ring) } }
    }

    override fun requestEndpoint(id: String, key: String) {
        scope.launch { calls[id]?.commands?.trySend(Command.Endpoint(key)) }
    }

    override fun phoneCallOver() {
        scope.launch {
            if (!isSystemHold) return@launch
            isSystemHold = false
            retryNow()
        }
    }

    // region Adding

    private fun add(id: String, isIncoming: Boolean) {
        if (calls.containsKey(id) || actions == null || !isRegistered) return
        val call = TelecomCall(id, isIncoming)
        // Telecom places no call while another still connects («already another call connecting», a dialog of the system's). One it refused
        // to end before isn't waited for
        val leaving = if (isIncoming) emptyList() else calls.values.filter { it.isLeaving && !it.isEndRefused }.mapNotNull { it.job }
        calls[id] = call
        call.job = scope.launch { run(call, leaving) }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun run(call: TelecomCall, leaving: List<Job>) {
        val isTaken = AtomicBoolean(false)
        var isGone = false
        try {
            val described = actions?.describe(call.id, call.isIncoming)
            // The ring or the call went while it was being described: nothing to add
            if (described == null || calls[call.id] !== call) {
                isGone = true
                return
            }
            // A row that can't be made leaves the call out of the log, never out of Telecom
            val log = runCatchingExceptions { callLog.entryOf(described) }
                .onFailure { Timber.w("A call's row in the call log couldn't be made: %s", it.javaClass.simpleName) }
                .getOrNull()
            val attributes = described.copy(log = log)
            call.isVideo = attributes.isVideo
            withTimeoutOrNull(LEAVING_BOUND) { leaving.joinAll() }
            adding.lock()
            try {
                // The ring ended while its row was made or another call was being added: nothing to add, nothing lost
                if (call.isEndedBeforeAdding) {
                    isGone = true
                    return
                }
                platform.addCall(attributes, callbacks(call)) { control ->
                    if (isTaken.compareAndSet(false, true)) adding.unlock()
                    if (log != null) {
                        scope.launch {
                            call.loggedAs = control.callId
                            callLog.logged(control.callId, attributes.copy(ring = call.ring ?: attributes.ring))
                        }
                    }
                    call.control = control
                    call.state = if (call.isIncoming) State.RINGING else State.DIALING
                    call.consumer = scope.launch { serve(call, control) }
                }
            } finally {
                if (isTaken.compareAndSet(false, true)) {
                    adding.unlock()
                    call.isNeverTaken = true
                }
            }
        } catch (e: CancellationException) {
            isGone = true
            throw e
        } catch (e: Exception) {
            // Whatever the reason (code 5 included), the call goes on as the app's own (§ 2 «Failure»)
            Timber.w("Telecom couldn't take a call: %s", e.javaClass.simpleName)
        } finally {
            // Telecom is done with the call, or never had it
            call.consumer?.cancel()
            calls.remove(call.id, call)
            staleCopies.remove(call.id, call)
            if (call.isNeverTaken && !isGone) listener?.onTelecomLost(call.id)
            reconcile()
        }
    }

    /** The call's commands in order, and its endpoints for the call audio, while Telecom has it. */
    private suspend fun serve(call: TelecomCall, control: TelecomControl) = coroutineScope {
        launch {
            combine(control.endpoints, control.currentEndpoint) { available, current -> available to current }
                .collect { (available, current) -> listener?.onEndpoints(call.id, available, current) }
        }
        for (command in call.commands) execute(call, control, command)
    }

    // endregion

    // region The registry's steps

    private suspend fun execute(call: TelecomCall, control: TelecomControl, command: Command) {
        if (call.isEndRefused && command is Command.Step && command.step is TelecomStep.Disconnect) return endAgain(call, control, command.step.end)
        if (call.isOver) return
        when (command) {
            is Command.Step -> when (val step = command.step) {
                is TelecomStep.Answer -> if (call.isAnsweredByTelecom) {
                    call.state = State.ACTIVE
                } else if (call.state == State.RINGING) {
                    // Refused (a phone call that can't be held): the answered call is the app's own, held by that phone call
                    if (call.activating { control.answer(call.isVideo) }) call.state = State.ACTIVE else handBack(call, control)
                }
                is TelecomStep.Hold -> {
                    call.isHeldByRegistry = true
                    call.isHeldByTelecom = false
                    if (call.state == State.ACTIVE) {
                        call.isAskingInactive = true
                        if (control.setInactive()) call.state = State.INACTIVE
                        call.isAskingInactive = false
                    }
                }
                is TelecomStep.Resume -> {
                    call.isHeldByRegistry = false
                    // A phone call that holds ours keeps it held; the audio mode says when it is over (phoneCallOver)
                    if (call.state == State.INACTIVE && !isSystemHold && call.activating { control.setActive() }) call.state = State.ACTIVE
                }
                is TelecomStep.Disconnect -> {
                    call.isOver = true
                    call.isEndRefused = !control.disconnect(step.end)
                }
                is TelecomStep.AddIncoming, is TelecomStep.AddOutgoing -> Unit
            }
            Command.Connected -> if (call.state == State.DIALING) {
                if (call.activating { control.setActive() }) call.state = State.ACTIVE else handBack(call, control)
            }
            is Command.Endpoint -> control.requestEndpoint(command.key)
            Command.ResumeIfHeldByTelecom -> if (shouldResume(call)) {
                if (call.activating { control.setActive() }) {
                    call.state = State.ACTIVE
                    call.isHeldByTelecom = false
                    call.resumeTries = 0
                } else {
                    // Refused (code 4 while a phone call tears down): still held by Telecom, asked again
                    waitToResume(call)
                }
            }
        }
        reconcile()
    }

    /** The end Telecom refused, asked a last time: refused again, our side lets its copy go, as [endStaleCopy] does. */
    private suspend fun endAgain(call: TelecomCall, control: TelecomControl, end: TelecomEnd) {
        call.isEndRefused = false
        if (control.disconnect(end)) return
        Timber.w("Telecom refused twice to end a call")
        call.job?.cancel()
    }

    /**
     * Telecom held [call] (for another call of ours, or for a call that is over now) and the registry still has it as its active
     * call, with no other call of ours being answered or active: Telecom is told so, as nothing else would (T0).
     */
    private fun shouldResume(call: TelecomCall): Boolean {
        val s = slots
        return call.state == State.INACTIVE && call.isHeldByTelecom && !call.isResumeWaiting && !call.isHeldByRegistry && !isSystemHold &&
            s.active?.id == call.id && call.id !in s.ending && s.accepted == null &&
            calls.values.none { it !== call && it.state == State.ACTIVE }
    }

    private fun TelecomCall.isMakingTelecomHold() =
        state == State.ACTIVE || state == State.DIALING || isActivating || state == State.ADDING && !isIncoming

    private fun reconcile() {
        calls.values.filter(::shouldResume).forEach { it.commands.trySend(Command.ResumeIfHeldByTelecom) }
    }

    /** A refused resume is asked again after [RESUME_RETRY], [RESUME_TRIES] times, and at Telecom's or the audio's next word. */
    private fun waitToResume(call: TelecomCall) {
        call.isResumeWaiting = true
        if (++call.resumeTries > RESUME_TRIES) return
        scope.launch {
            delay(RESUME_RETRY)
            call.isResumeWaiting = false
            reconcile()
        }
    }

    private fun retryNow() {
        calls.values.forEach { it.isResumeWaiting = false }
        reconcile()
    }

    private inline fun TelecomCall.activating(block: () -> Boolean): Boolean {
        isActivating = true
        return try {
            block()
        } finally {
            isActivating = false
        }
    }

    /**
     * Telecom won't answer [call] or make it active: the call goes on as the app's own, its audio given back (with a phone call's
     * hold if one has the line, as on `main`), and Telecom's copy is ended without a word to the registry. Telecom's copy must not
     * stay: a car or a watch would still show it ringing or dialing. An end Telecom refuses is asked again after [END_RETRY]; refused
     * again, the copy is kept in [staleCopies] and its end asked once more when the registry ends the call. Nothing the copy says
     * meanwhile reaches the calls ([callbacks]).
     */
    private suspend fun handBack(call: TelecomCall, control: TelecomControl) {
        Timber.w("Telecom refused to make a call active: its audio is the app's own")
        call.isOver = true
        calls.remove(call.id, call)
        listener?.onTelecomLost(call.id)
        if (control.disconnect(TelecomEnd.LOCAL)) return
        // Kept before the wait: the call's end meanwhile reaches the copy (endStaleCopy), and this hand-back has nothing left to do
        staleCopies[call.id] = call
        // A refusal back to back gets the same answer: a moment later, Telecom may have finished what it was doing
        delay(END_RETRY)
        if (staleCopies[call.id] !== call) return
        if (control.disconnect(TelecomEnd.LOCAL)) {
            staleCopies.remove(call.id, call)
            return
        }
        Timber.w("Telecom refused to end a call handed back: asked again at the call's end")
    }

    /**
     * The registry ended a call whose Telecom copy outlived its hand-back: its end is asked a last time, and our side lets the copy go
     * whatever Telecom answers. Core-Telecom's session closes then, but doesn't end the system's call: a copy Telecom still refuses
     * to end stays until Telecom drops it.
     */
    private fun endStaleCopy(call: TelecomCall, end: TelecomEnd) {
        scope.launch {
            if (call.control?.disconnect(end) != true) Timber.w("Telecom refused to end a call handed back, at its end")
            call.job?.cancel()
        }
    }

    // endregion

    // region What Telecom asks

    private fun callbacks(call: TelecomCall) = object : TelecomCallbacks {
        override suspend fun onAnswer() = withContext(dispatcher) {
            val actions = actions
            check(actions != null && !call.isOver && slots.ringing?.id == call.id) { "No such ring" }
            call.isAnsweredByTelecom = true
            if (!call.activating { actions.answer(call.id) }) {
                call.isAnsweredByTelecom = false
                error("The ring couldn't be answered")
            }
            call.state = State.ACTIVE
        }

        override suspend fun onDisconnect(isRejected: Boolean) = withContext(dispatcher) {
            // Our own disconnect (the registry's end, a hand-back) needs no word back
            if (!call.isOver) {
                call.isOver = true
                actions?.ended(call.id, isRejected)
            }
        }

        override suspend fun onSetActive() = withContext(dispatcher) {
            // A call that is over (ended, or handed back with Telecom's copy left behind) has nothing to resume
            if (call.isOver) return@withContext
            call.state = State.ACTIVE
            call.isHeldByTelecom = false
            if (isSystemHold) {
                isSystemHold = false
                listener?.onSystemHold(false)
            }
            // A car's or a watch's swap: the registry makes the held call the active one
            if (slots.held?.id == call.id) actions?.resume(call.id)
            retryNow()
        }

        override suspend fun onSetInactive() = withContext(dispatcher) {
            // Nor to hold: a stale copy's hold is no phone call's, and holds none of ours
            if (call.isOver) return@withContext
            call.state = State.INACTIVE
            if (!call.isAskingInactive) call.isHeldByTelecom = true
            // Another call of ours, active, being made active or being dialed (Telecom holds ours as an outgoing call is added, API 37),
            // made Telecom hold this one: no phone call's hold (T0); resumed when that call is gone. Another call of ours that is held
            // or still ringing has nothing to do with it
            val isOurs = call.isAskingInactive || calls.values.any { it !== call && it.isMakingTelecomHold() }
            if (!isOurs && !isSystemHold) {
                isSystemHold = true
                listener?.onSystemHold(true)
            }
            retryNow()
        }
    }

    // endregion

    private companion object {
        /** How long a new call waits for Telecom to let go of the ones it takes the place of; it is added then all the same. */
        val LEAVING_BOUND = 2.seconds
        val RESUME_RETRY = 1.seconds
        const val RESUME_TRIES = 10

        /** A hand-back's end Telecom refused is asked again after this. */
        val END_RETRY = 500.milliseconds
    }
}
