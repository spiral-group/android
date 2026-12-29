/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.networkmonitor.api.NetworkMonitor
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenters
import io.element.android.libraries.matrix.ui.spiral.SpiralClientTask
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job

/** The owed removals of every account, one [OwedEnds] for each while it is open. */
fun interface AccountsOwedEnds {
    fun of(matrixClient: MatrixClient): OwedEnds
}

/** Each is made as its account opens, also for a push: what is still owed from before is sent though there is no call and no screen. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<AccountsOwedEnds>())
@ContributesIntoSet(AppScope::class, binding = binding<SpiralClientTask>())
class DefaultAccountsOwedEnds(
    private val centers: SpiralAgentCenters,
    private val texts: DataStoreOwedEnds,
    private val platformClientFactory: AgentPlatformClientFactory,
    private val networkMonitor: NetworkMonitor,
    private val foreground: AppForegroundStateService,
    private val dispatchers: CoroutineDispatchers,
    private val clock: CallClock,
    private val wallClock: SystemClock,
    private val work: OwedEndsWork,
) : AccountsOwedEnds, SpiralClientTask {
    /** By the client and not by the account: an account opened again is another client, whose text is read again. */
    private val open = HashMap<MatrixClient, OwedEnds>()

    override fun onClientOpened(matrixClient: MatrixClient) {
        of(matrixClient)
    }

    override fun of(matrixClient: MatrixClient): OwedEnds = synchronized(open) {
        open[matrixClient]?.let { return it }
        val sessions by lazy { platformClientFactory.create(matrixClient).voiceSessions }
        val ends = DefaultOwedEnds(
            createCore = centers::owedEnds,
            text = texts.of(matrixClient.sessionId),
            send = { sessions.endOrPurgeRaw(it).toEndAnswer() },
            setWork = { atMs -> work.set(matrixClient.sessionId, atMs) },
            scope = matrixClient.sessionCoroutineScope,
            dispatcher = dispatchers.computation.limitedParallelism(1),
            clock = clock,
            wallClock = wallClock,
            isOnline = networkMonitor.connectivity.map { it == NetworkStatus.Connected },
            isInForeground = foreground.isInForeground,
        )
        open[matrixClient] = ends
        matrixClient.sessionCoroutineScope.coroutineContext.job.invokeOnCompletion { synchronized(open) { open -= matrixClient } }
        ends
    }
}
