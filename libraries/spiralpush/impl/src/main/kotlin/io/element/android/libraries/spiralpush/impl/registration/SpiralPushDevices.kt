/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.RegisterPushDeviceRequest
import io.element.android.libraries.agentplatform.api.model.RemovePushDeviceRequest
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.impl.BuildConfig
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.spiralpush.api.SpiralNotificationsAllowed
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The phone in the platform's push registry, which the orchestrator sends approvals, verifications and the feed's activity to,
 * with no Matrix event (ADR-0057; A13 § 5.3).
 *
 * One rule, applied by [reconcile] whatever changed: **the phone is registered for a session exactly when the session is signed
 * in, its notifications can be shown (the switch, the system's permission, a channel of these pushes), and it has a push key at
 * Spiral's gateway.** Every path only changes an input and calls it:
 * the pusher's registration and removal (start, a new Firebase id, the switch, the provider), a grant or a revoke, a sign-out and
 * a refused one, the app PIN's lockout, the worker. The state is written before the request is sent.
 */
interface SpiralPushDevices {
    /**
     * The session's push key at Spiral's own gateway, after the Matrix pusher was registered there; `null` when it was removed or
     * another provider took over. Then the rule is applied, and a key is registered again even if the platform has it: this comes
     * at every start, and the platform keeps a person's 20 newest devices. Never fails the caller.
     */
    suspend fun setPushKey(matrixClient: MatrixClient, pushKey: String?)

    /** The pusher of [pushKey] was removed: the switch, the provider's change. The current key is then none, an older one stays. */
    suspend fun removePushKey(matrixClient: MatrixClient, pushKey: String)

    /** Applies the rule now; what may pass (offline, 5xx, 429) is tried again in the background, anything else is not. */
    suspend fun reconcile(matrixClient: MatrixClient)

    /** One attempt at the rule, for the worker: nothing is scheduled or cancelled; a key the platform has is not sent again. */
    suspend fun reconcileOnce(matrixClient: MatrixClient): Outcome

    /** The rule, in the background, once there is a network. */
    suspend fun later(sessionId: SessionId)

    /**
     * The person signs out, while the token works (A13 § 5.6): the session counts as signed out from now on, and its rows are
     * removed within [END_BOUND]. The record is written first, so a removal cut short, by the bound or by the caller's own, still
     * says what may be on the server and that nothing is confirmed there. Never fails the caller.
     */
    suspend fun endSession(matrixClient: MatrixClient)

    /** Between [endSession] and the session's removal or [sessionStays]: a push that comes meanwhile is not shown. */
    fun isSigningOut(sessionId: SessionId): Boolean

    /** The server refused the sign-out and the session stays: it is signed in again, and its key is registered again, whatever the removal did. */
    fun sessionStays(sessionId: SessionId)

    /** In order of weight: a step that may pass later makes the whole of it tried again. */
    enum class Outcome { Done, GiveUp, Retry }

    companion object {
        /** Shorter than the sign-out's own bound for all its steps (3 s), so this ends, and logs, before that one cancels it. */
        val END_BOUND: Duration = 2.seconds
    }
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<SpiralPushDevices>())
class DefaultSpiralPushDevices(
    private val storeFactory: SpiralPushDeviceStoreFactory,
    private val sessionStore: SessionStore,
    private val notificationsAllowed: SpiralNotificationsAllowed,
    private val agentPlatformClientFactory: AgentPlatformClientFactory,
    private val pushClientSecret: PushClientSecret,
    private val workManagerScheduler: WorkManagerScheduler,
    private val requestBuilderFactory: SpiralPushDeviceRequestBuilder.Factory,
    sessionObserver: SessionObserver,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : SpiralPushDevices, SessionListener {
    private val mutexes = ConcurrentHashMap<SessionId, Mutex>()

    /** Signing out: in memory only, as a process that dies meanwhile has either signed out or kept the session, and registers then. */
    private val ending: MutableSet<SessionId> = ConcurrentHashMap.newKeySet()

    init {
        sessionObserver.addListener(this)
    }

    override suspend fun setPushKey(matrixClient: MatrixClient, pushKey: String?) {
        storeFactory.getOrCreate(matrixClient.sessionId).update { it.copy(pushKey = pushKey) }
        reconcile(matrixClient, refresh = true)
    }

    override suspend fun removePushKey(matrixClient: MatrixClient, pushKey: String) {
        storeFactory.getOrCreate(matrixClient.sessionId).update { if (it.pushKey == pushKey) it.copy(pushKey = null) else it }
        reconcile(matrixClient)
    }

    override suspend fun reconcile(matrixClient: MatrixClient) = reconcile(matrixClient, refresh = false)

    private suspend fun reconcile(matrixClient: MatrixClient, refresh: Boolean) {
        when (attempt(matrixClient, refresh)) {
            SpiralPushDevices.Outcome.Retry -> later(matrixClient.sessionId)
            SpiralPushDevices.Outcome.Done, SpiralPushDevices.Outcome.GiveUp ->
                workManagerScheduler.cancel(matrixClient.sessionId, WorkManagerRequestType.SPIRAL_PUSH_DEVICE)
        }
    }

    override suspend fun reconcileOnce(matrixClient: MatrixClient): SpiralPushDevices.Outcome = attempt(matrixClient, refresh = false)

    /** The rule; [refresh]: register the key also when the platform has it. */
    private suspend fun attempt(matrixClient: MatrixClient, refresh: Boolean): SpiralPushDevices.Outcome {
        val sessionId = matrixClient.sessionId
        return mutexes.getOrPut(sessionId) { Mutex() }.withLock {
            val store = storeFactory.getOrCreate(sessionId)
            val state = store.state()
            val desired = state.pushKey?.takeIf { isRegistrable(sessionId) }
            val stale = state.onServer - setOfNotNull(desired)
            val register = desired?.takeIf { refresh || it != state.registered }
            if (register == null && stale.isEmpty()) return@withLock SpiralPushDevices.Outcome.Done
            val notifications = agentPlatformClientFactory.create(matrixClient).notifications
            var outcome = SpiralPushDevices.Outcome.Done
            // Register before removing: on a rotation there is no gap, they are different keys
            if (register != null) {
                store.update { it.copy(onServer = it.onServer + register) }
                val answered = notifications.registerPushDevice(
                    RegisterPushDeviceRequest(
                        appId = BuildConfig.PUSHER_APP_ID,
                        pushkey = register,
                        clientSecret = pushClientSecret.getSecretForUser(sessionId),
                    )
                ).outcome(isRemoval = false)
                if (answered == SpiralPushDevices.Outcome.Done) store.update { it.copy(registered = register) }
                outcome = worst(outcome, answered)
            }
            var removed = 0
            for (key in stale) {
                val answered = notifications.removePushDevice(RemovePushDeviceRequest(pushkey = key)).outcome(isRemoval = true)
                if (answered == SpiralPushDevices.Outcome.Done) {
                    removed++
                    store.update { it.copy(onServer = it.onServer - key, registered = it.registered.takeIf { r -> r != key }) }
                }
                outcome = worst(outcome, answered)
            }
            // Counts only, never a key
            Timber.i("Push registry: ${if (register != null) 1 else 0} registration, $removed of ${stale.size} removals, $outcome")
            outcome
        }
    }

    override suspend fun later(sessionId: SessionId) {
        workManagerScheduler.submit(requestBuilderFactory.create(sessionId))
    }

    override suspend fun endSession(matrixClient: MatrixClient) {
        val sessionId = matrixClient.sessionId
        ending += sessionId
        workManagerScheduler.cancel(sessionId, WorkManagerRequestType.SPIRAL_PUSH_DEVICE)
        // Before any request: from here nothing is confirmed on the server. The keys stay in onServer, as what may be there, and the
        // key itself stays, for a sign-out the server refuses
        storeFactory.getOrCreate(sessionId).update { it.copy(registered = null) }
        val outcome = withTimeoutOrNull(SpiralPushDevices.END_BOUND) { runCatchingExceptions { attempt(matrixClient, refresh = false) }.getOrNull() }
        if (outcome != SpiralPushDevices.Outcome.Done) Timber.w("The push registry could not be told of the sign-out: ${outcome ?: "timeout"}")
    }

    override fun isSigningOut(sessionId: SessionId): Boolean = sessionId in ending

    override fun sessionStays(sessionId: SessionId) {
        if (!ending.remove(sessionId)) return
        appCoroutineScope.launch {
            // Registered again whatever the removal did, also by a worker that doesn't refresh
            storeFactory.getOrCreate(sessionId).update { it.copy(registered = null) }
            later(sessionId)
        }
    }

    override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
        val sessionId = SessionId(userId)
        // Its work goes with every other kind of the session's (DefaultWorkManagerScheduler)
        storeFactory.getOrCreate(sessionId).reset()
        mutexes.remove(sessionId)
        ending.remove(sessionId)
    }

    /** The session is signed in, not signing out, and its notifications can be shown. */
    private suspend fun isRegistrable(sessionId: SessionId): Boolean =
        sessionId !in ending && sessionStore.getSession(sessionId.value) != null && notificationsAllowed.direct(sessionId)

    private fun AgentPlatformResult<Unit>.outcome(isRemoval: Boolean): SpiralPushDevices.Outcome {
        val error = errorOrNull() ?: return SpiralPushDevices.Outcome.Done
        // Never the key or the secret in a log: the error's message holds a status or a class name only
        Timber.w("The platform's push registry refused a ${if (isRemoval) "removal" else "registration"}: ${error.message}")
        return when (error) {
            // A removal of a key the platform can't have is as good as done; a registration it refuses won't pass later
            is AgentPlatformError.Http -> when {
                error.status == 400 -> if (isRemoval) SpiralPushDevices.Outcome.Done else SpiralPushDevices.Outcome.GiveUp
                error.status == 429 || error.status >= 500 -> SpiralPushDevices.Outcome.Retry
                // 401 after the client's own refresh: the session is ending
                else -> SpiralPushDevices.Outcome.GiveUp
            }
            is AgentPlatformError.Network -> SpiralPushDevices.Outcome.Retry
            is AgentPlatformError.Decoding, is AgentPlatformError.InvalidRequest, is AgentPlatformError.NoPlatform -> SpiralPushDevices.Outcome.GiveUp
        }
    }

    private fun worst(a: SpiralPushDevices.Outcome, b: SpiralPushDevices.Outcome) = if (b.ordinal > a.ordinal) b else a
}
