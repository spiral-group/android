/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.features.networkmonitor.api.NetworkMonitor
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.coroutine.childScope
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientObject
import io.element.android.libraries.platformsync.api.PlatformSyncAddress
import io.element.android.libraries.platformsync.api.PlatformSyncEngine
import io.element.android.libraries.platformsync.api.SessionStartHook
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Runs the SDK's platform sync (R1) while the session's screens are there: started with them, in the app's language, told when the app
 * comes to the foreground or leaves it and when the network comes back or is another one, and stopped with them. The stream's position is the SDK's.
 *
 * A sign-out stops it before the logout request in the Matrix client itself (`RustMatrixClient`), whatever screen asked for it.
 *
 * One per Matrix client ([PlatformSyncLifecycles]): an activity made anew in the same language hands the screens over, and the stream goes
 * on; made anew in another, the screens end and start again, and the stream starts in the new language.
 */
class PlatformSyncLifecycle(
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val engine: PlatformSyncEngine,
    private val address: PlatformSyncAddress,
    private val appForegroundStateService: AppForegroundStateService,
    private val networkMonitor: NetworkMonitor,
    private val defaultNetwork: DefaultNetwork,
) : SessionStartHook {
    private val lock = Any()
    private var scope: CoroutineScope? = null

    /** The network the stream was last told of or opened on, kept over a stop: the phone may be on another one at the next start. */
    @Volatile private var lastNetwork: Long? = null

    override fun onSessionStarted() {
        // An account whose server has no platform has no stream.
        if (address.platformUrl() == null) return
        val started = synchronized(lock) {
            if (scope != null) return
            sessionCoroutineScope.childScope(dispatchers.computation, "PlatformSyncLifecycle").also {
                scope = it
                // With a per-app language Android makes the screens anew, so their start reads it again.
                engine.setLanguage(Locale.getDefault().toLanguageTag())
                engine.start(inBackground = !appForegroundStateService.isInForeground.value)
            }
        }
        // From the value they have when the collection begins, which may be newer than the one start() read: a cold start's ON_START can
        // come in between. Both calls are safe to repeat.
        started.launch {
            appForegroundStateService.isInForeground.collect { engine.setForeground(it) }
        }
        started.launch {
            // Not the state it finds: the stream is just being opened, and would be dropped for another connection
            networkMonitor.connectivity.drop(1).filter { it == NetworkStatus.Connected }.collect { engine.retryNow() }
        }
        // Another network that takes over with no gap, which the monitor doesn't tell; it alone tells of one back under a VPN, whose own
        // network never went. The stream is opened anew once for both: one just opened on a new connection stays
        started.launch {
            defaultNetwork.handles.collect { network ->
                val isAnother = lastNetwork?.let { it != network } == true
                lastNetwork = network
                if (isAnother) engine.retryNow()
            }
        }
    }

    override fun onSessionEnded() {
        val stopped = synchronized(lock) {
            val current = scope ?: return
            scope = null
            engine.stop()
            current
        }
        stopped.cancel()
    }
}

/** Each client's [PlatformSyncLifecycle], made by the first session graph over it. */
@SingleIn(AppScope::class)
@Inject
class PlatformSyncLifecycles : PerClientObject<PlatformSyncLifecycle>()

@BindingContainer
@ContributesTo(SessionScope::class)
object PlatformSyncBindingContainer {
    @Provides
    @IntoSet
    fun providesPlatformSyncLifecycle(
        lifecycles: PlatformSyncLifecycles,
        matrixClient: MatrixClient,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
        dispatchers: CoroutineDispatchers,
        engine: PlatformSyncEngine,
        address: PlatformSyncAddress,
        appForegroundStateService: AppForegroundStateService,
        networkMonitor: NetworkMonitor,
        defaultNetwork: DefaultNetwork,
    ): SessionStartHook = lifecycles.of(matrixClient) {
        PlatformSyncLifecycle(sessionCoroutineScope, dispatchers, engine, address, appForegroundStateService, networkMonitor, defaultNetwork)
    }
}
