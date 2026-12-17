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
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.api.PushService
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralpush.api.SpiralNotificationsAllowed
import io.element.android.libraries.spiralpush.api.SpiralPushStateCheck
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Nothing tells the app when its notifications are allowed or blocked in the system's settings (C4), and the first run registers
 * on verified, before it asks for the permission. So whenever the app comes to the front or goes to the back, each signed-in session
 * is brought in line: the pusher registered when notifications can be shown and there is none, removed when
 * they can't and there is one; then the registry's rule ([SpiralPushDevices]), which also reads the channels.
 */
fun interface SpiralPushStateWatcher {
    /** Once per process; the activity may be made again. */
    fun start()
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<SpiralPushStateWatcher>())
@ContributesBinding(AppScope::class, binding = binding<SpiralPushStateCheck>())
class DefaultSpiralPushStateWatcher(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val appForegroundStateService: AppForegroundStateService,
    private val sessionStore: SessionStore,
    private val matrixClientProvider: MatrixClientProvider,
    private val pushService: PushService,
    private val userPushStoreFactory: UserPushStoreFactory,
    private val notificationsAllowed: SpiralNotificationsAllowed,
    private val spiralPushDevices: SpiralPushDevices,
) : SpiralPushStateWatcher, SpiralPushStateCheck {
    private val started = AtomicBoolean(false)

    override fun start() {
        if (!started.compareAndSet(false, true)) return
        appCoroutineScope.launch {
            appForegroundStateService.isInForeground.collect { check() }
        }
    }

    override fun checkNow() {
        appCoroutineScope.launch { check() }
    }

    suspend fun check() {
        for (session in sessionStore.getAllSessions()) {
            val sessionId = SessionId(session.userId)
            runCatchingExceptions { check(sessionId) }.onFailure { Timber.w("The push state could not be checked: ${it.javaClass.simpleName}") }
        }
    }

    private suspend fun check(sessionId: SessionId) {
        // Restored if need be: at a start the first change comes before the session's flow restored it, and a revoke always
        // comes with a new process
        val client = matrixClientProvider.getOrRestore(sessionId).getOrElse { return }
        val allowed = notificationsAllowed(sessionId)
        val registeredKey = userPushStoreFactory.getOrCreate(sessionId).getCurrentRegisteredPushKey()
        when {
            // AccountNotVerified and the rest are upstream's to say
            allowed && registeredKey == null -> pushService.ensurePusherIsRegistered(client)
            !allowed && registeredKey != null -> pushService.getCurrentPushProvider(sessionId)?.unregister(client)
        }
        spiralPushDevices.reconcile(client)
    }
}
