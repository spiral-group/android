/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import androidx.core.telecom.CallException
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Telecom as [DefaultCallTelecom] sees it: each added call's control, keyed by its title (the tests title a call by its id). */
class FakeTelecomPlatform : TelecomPlatform {
    var registers = true
    var registrations = 0
    val added = mutableListOf<TelecomCallAttributes>()
    val controls = mutableMapOf<String, FakeTelecomControl>()

    /** What adding a call throws, if anything. */
    var addFailure: Exception? = null

    /** Telecom takes a call once this completes; null: at once. */
    var ready: CompletableDeferred<Unit>? = null

    /** Telecom's own rule (T0): a call added while another is still being added is refused, code 5. */
    var refusesWhileAdding = false
    private var beingAdded = 0

    /** The next add is never answered by Telecom: Core-Telecom 1.1.0 gives up after its 5 s (`ADD_CALL_TIMEOUT`), code 6. */
    var nextAddNeverAnswered = false

    override fun register(): Boolean {
        registrations++
        return registers
    }

    override suspend fun addCall(call: TelecomCallAttributes, callbacks: TelecomCallbacks, onReady: (TelecomControl) -> Unit) {
        added += call
        addFailure?.let { throw it }
        if (nextAddNeverAnswered) {
            nextAddNeverAnswered = false
            beingAdded++
            try {
                delay(5_000)
            } finally {
                beingAdded--
            }
            throw CallException(CallException.ERROR_OPERATION_TIMED_OUT)
        }
        if (refusesWhileAdding && beingAdded > 0) throw CallException(CallException.ERROR_CALL_NOT_PERMITTED_AT_PRESENT_TIME)
        val control = FakeTelecomControl(callbacks, callId = "00000000-0000-4000-8000-%012d".format(added.size))
        controls[call.title] = control
        beingAdded++
        try {
            ready?.await()
        } finally {
            beingAdded--
        }
        onReady(control)
        try {
            control.over.await()
        } catch (e: CancellationException) {
            control.isLetGo = true
            throw e
        }
    }
}

/** One call's control: what was asked of it, in order, and the callbacks to play Telecom with. */
class FakeTelecomControl(val callbacks: TelecomCallbacks, override val callId: String = "00000000-0000-4000-8000-000000000000") : TelecomControl {
    val asked = mutableListOf<String>()
    var answerResult = true
    var setActiveResult = true
    val over = CompletableDeferred<Unit>()

    /** How many disconnects Telecom refuses before it takes one. */
    var disconnectRefusals = 0

    /** Our side let the call go while Telecom still had it (its `addCall` cancelled). */
    var isLetGo = false

    /** What Telecom does while it answers this call or makes it active: hold another call (T0). */
    var whileActivating: suspend () -> Unit = {}

    override suspend fun answer(isVideo: Boolean): Boolean {
        asked += if (isVideo) "answer:video" else "answer:audio"
        whileActivating()
        return answerResult
    }

    override suspend fun setActive(): Boolean {
        asked += "setActive"
        whileActivating()
        return setActiveResult
    }

    override suspend fun setInactive(): Boolean {
        asked += "setInactive"
        return true
    }

    override suspend fun disconnect(end: TelecomEnd): Boolean {
        asked += "disconnect:$end"
        if (disconnectRefusals > 0) {
            disconnectRefusals--
            return false
        }
        over.complete(Unit)
        return true
    }

    override suspend fun requestEndpoint(key: String): Boolean {
        asked += "endpoint:$key"
        return true
    }

    override val endpoints = MutableStateFlow<List<TelecomEndpoint>>(emptyList())
    override val currentEndpoint = MutableStateFlow<TelecomEndpoint?>(null)
}

/** The registry's side: what Telecom asked of it. */
class FakeTelecomActions : TelecomActions {
    var isVideo = false
    var describes: (String) -> Boolean = { true }
    var answerResult = true
    val answered = mutableListOf<String>()
    val ended = mutableListOf<Pair<String, Boolean>>()
    val resumed = mutableListOf<String>()

    override suspend fun describe(id: String, isIncoming: Boolean) =
        if (describes(id)) TelecomCallAttributes(title = id, isIncoming = isIncoming, isVideo = isVideo) else null

    override suspend fun answer(id: String): Boolean {
        answered += id
        return answerResult
    }

    override fun ended(id: String, isRejected: Boolean) {
        ended += id to isRejected
    }

    override fun resume(id: String) {
        resumed += id
    }
}

/** The call audio's side: what Telecom told it. */
class FakeTelecomAudioListener : TelecomAudioListener {
    val endpoints = mutableListOf<Pair<String, List<TelecomEndpoint>>>()
    val systemHolds = mutableListOf<Boolean>()
    val lost = mutableListOf<String>()

    override fun onEndpoints(id: String, available: List<TelecomEndpoint>, current: TelecomEndpoint?) {
        endpoints += id to available
    }

    override fun onSystemHold(isHeld: Boolean) {
        systemHolds += isHeld
    }

    override fun onTelecomLost(id: String) {
        lost += id
    }
}

/** The call log's side: the row each call is given, and the redials kept. */
class FakeTelecomCallLog : TelecomCallLog {
    var entry: (TelecomCallAttributes) -> TelecomLogEntry? = { null }

    /** The row is made once this completes: a slow book. */
    var waitFor: CompletableDeferred<Unit>? = null
    val logged = mutableListOf<Pair<String, TelecomCallAttributes>>()

    override suspend fun entryOf(call: TelecomCallAttributes): TelecomLogEntry? {
        waitFor?.await()
        return entry(call)
    }

    override suspend fun logged(callId: String, call: TelecomCallAttributes) {
        logged += callId to call
    }

    val rang = mutableListOf<Pair<String, SpiralCallQuery>>()

    override suspend fun rang(callId: String, ring: SpiralCallQuery) {
        rang += callId to ring
    }
}

/** The redials kept, in memory. */
class FakeCallBackTable : CallBackTable {
    val calls = LinkedHashMap<String, CallBackTarget>()
    var readFailure: Exception? = null
    val clearedSessions = mutableListOf<SessionId>()

    val rings = LinkedHashMap<String, SpiralCallQuery>()

    override suspend fun record(callId: String, target: CallBackTarget, ring: SpiralCallQuery?) {
        calls[callId] = target
        ring?.let { rings[callId] = it }
    }

    override suspend fun rang(callId: String, ring: SpiralCallQuery) {
        rings[callId] = ring
    }

    override suspend fun rings(sessionId: SessionId): List<SpiralCallQuery> = rings.filterKeys { calls[it]?.sessionId == sessionId }.values.toList()

    override suspend fun forget(sessionId: SessionId, ringIds: Set<EventId>) {
        calls.keys.removeAll { calls[it]?.sessionId == sessionId && rings[it]?.callId in ringIds }
    }

    override suspend fun find(callId: String): Result<CallBackTarget?> = readFailure?.let { Result.failure(it) } ?: Result.success(calls[callId])

    override suspend fun clear() = calls.clear()

    override suspend fun clearSession(sessionId: SessionId) {
        clearedSessions += sessionId
        calls.values.removeAll { it.sessionId == sessionId }
    }

    override suspend fun retainOnly(sessionIds: Set<SessionId>) {
        calls.values.removeAll { it.sessionId !in sessionIds }
    }
}
