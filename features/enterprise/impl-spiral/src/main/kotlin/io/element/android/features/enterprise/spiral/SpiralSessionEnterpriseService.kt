/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientMemory
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import io.element.android.libraries.platformsync.api.SessionStartHook
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * How long the session's hooks wait, once a client's last screens are gone, for the screens of an activity made anew: the system makes the
 * new activity after the old one is destroyed, within a second or so. Screens closed for good end the hooks this much later.
 */
internal val SCREENS_HANDOVER: Duration = 10.seconds

@ContributesBinding(SessionScope::class)
@SingleIn(SessionScope::class)
class SpiralSessionEnterpriseService(
    private val startHooks: Set<SessionStartHook>,
    private val tasks: Set<SpiralSessionTask>,
    matrixClient: MatrixClient,
    screensMemory: SessionScreensMemory,
    private val handover: Duration,
    private val language: () -> String,
) : SessionEnterpriseService {
    @Inject
    constructor(
        startHooks: Set<SessionStartHook>,
        tasks: Set<SpiralSessionTask>,
        matrixClient: MatrixClient,
        screensMemory: SessionScreensMemory,
    ) : this(startHooks, tasks, matrixClient, screensMemory, SCREENS_HANDOVER, { Locale.getDefault().toLanguageTag() })

    private val nodes = AtomicInteger()

    /** The client's screens, across the session graphs made over it: whether its hooks run, and when they end. */
    private val screens = screensMemory.of(matrixClient)

    /** The client's scope, which a hand-over waits in: the hooks' end needs no screen. */
    private val clientScope = matrixClient.sessionCoroutineScope

    /** The session's tasks, from the first of its nodes to the last: not a child of either, so a node made anew doesn't end them. */
    private var tasksJob: Job? = null

    /**
     * Upstream calls this once in the lifecycle scope of the session's node, so a coroutine left in the caller's ends with that node.
     * The session's graph, and what it holds, is let go with the node as well; the Matrix client, and its coroutine scope, can outlive both.
     */
    override suspend fun init() {
        CoroutineScope(currentCoroutineContext()).launch(start = CoroutineStart.UNDISPATCHED) {
            if (nodes.incrementAndGet() == 1) {
                screens.graphStarted(startHooks, language())
                startTasks(currentCoroutineContext()[ContinuationInterceptor])
            }
            try {
                awaitCancellation()
            } finally {
                if (nodes.decrementAndGet() == 0) {
                    stopTasks()
                    screens.graphEnded(clientScope, handover)
                }
            }
        }
    }

    @Synchronized
    private fun startTasks(dispatcher: CoroutineContext?) {
        if (tasks.isEmpty()) return
        val failures = CoroutineExceptionHandler { _, error -> Timber.e(error, "A session task failed") }
        // The run before, cancelled with the last node, may still finish a write it doesn't cancel: one run at a time
        val previous = tasksJob
        val job = SupervisorJob()
        val scope = CoroutineScope(job + failures + (dispatcher ?: EmptyCoroutineContext))
        scope.launch {
            previous?.join()
            tasks.forEach { task -> scope.launch { task.run() } }
        }
        tasksJob = job
    }

    @Synchronized
    private fun stopTasks() {
        // Kept, so that the next run waits for it to end
        tasksJob?.cancel()
    }

    // Calls are on: they are Spiral's own (features/spiralcall, ADR-0079), in direct chats and groups, started through upstream's
    // entry point.
    override suspend fun isElementCallAvailable() = true

    override suspend fun tweakMasUrl(url: String) = url

    override suspend fun isEncryptionDisabledByHomeserver() = false

    override suspend fun arePublicRoomsDisabledByHomeserver() = false
}

/**
 * A client's session screens across the session graphs made over it, for its [SessionStartHook]s: they start with its first graph's screens
 * and end a [SCREENS_HANDOVER] after its last graph's, unless another graph's screens came meanwhile with the same hooks in the same
 * language. A graph made anew because the language changed, or with hooks of its own, ends what ran and starts its hooks again: what a hook
 * read in the old language is read anew.
 *
 * The one [PerClientMemory] value that holds its client, through the hooks it started: only while they run, since the last graph's end
 * lets them go after the hand-over, so the client can still go with its last graph.
 */
class ClientScreens {
    private var graphs = 0
    private var started: Set<SessionStartHook>? = null
    private var language: String? = null

    /** Moves with every graph's start: a hand-over's end that finds it moved has nothing to end. */
    private var generation = 0L

    fun graphStarted(hooks: Set<SessionStartHook>, language: String) {
        val (toEnd, toStart) = synchronized(this) {
            graphs++
            generation++
            val running = started
            if (running == hooks && this.language == language) return
            started = hooks
            this.language = language
            running to hooks
        }
        toEnd?.forEach { it.onSessionEnded() }
        toStart.forEach { it.onSessionStarted() }
    }

    fun graphEnded(scope: CoroutineScope, handover: Duration) {
        val ended = synchronized(this) {
            if (--graphs > 0) return
            generation
        }
        // Atomic, so that the end comes even when the client's scope is cancelled meanwhile (a sign-out): at once, then
        scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                delay(handover)
            } finally {
                val toEnd = synchronized(this@ClientScreens) {
                    if (generation == ended && graphs == 0) started.also { started = null } else null
                }
                toEnd?.forEach { it.onSessionEnded() }
            }
        }
    }
}

/** Each client's [ClientScreens] ([PerClientMemory]). */
@SingleIn(AppScope::class)
@Inject
class SessionScreensMemory : PerClientMemory<ClientScreens>(::ClientScreens)
