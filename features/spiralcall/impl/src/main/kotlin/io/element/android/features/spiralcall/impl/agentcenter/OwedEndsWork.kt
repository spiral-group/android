/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.workmanager.api.WorkManagerRequestBuilder
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerRequestWrapper
import io.element.android.libraries.workmanager.api.WorkManagerScheduler
import io.element.android.libraries.workmanager.api.WorkManagerWorkerType
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import io.element.android.libraries.workmanager.api.workManagerTag
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * What brings the app back for a removal the server never answered, once Android has ended its process: one job an account, there for as long
 * as something is owed, also while the app is in front, since nobody is told before a process dies. When it runs is Rust's.
 */
interface OwedEndsWork {
    /** Rust looks next at [atMs], by the calls' clock; null when nothing is owed, and the job goes. */
    suspend fun set(sessionId: SessionId, atMs: Long?)

    /**
     * The job itself: what [block] sets meanwhile is set after it, as a job replaced by the next one is stopped. Null, and [block] not run,
     * when the account is signed out: what it owed went with it, and no job follows.
     */
    suspend fun <T : Any> running(sessionId: SessionId, block: suspend () -> T): T?
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultOwedEndsWork(
    private val scheduler: WorkManagerScheduler,
    private val sessionStore: SessionStore,
    private val clock: CallClock,
) : OwedEndsWork {
    private class Job(var isRunning: Boolean = false, var nextAtMs: Long? = null, var isSet: Boolean = false)

    private val mutex = Mutex()
    private val jobs = HashMap<SessionId, Job>()

    override suspend fun set(sessionId: SessionId, atMs: Long?) = mutex.withLock {
        val job = jobs.getOrPut(sessionId, ::Job)
        val isSame = job.isSet && job.nextAtMs == atMs
        job.nextAtMs = atMs
        when {
            job.isRunning || isSame -> Unit
            atMs != null -> job.submit(sessionId, atMs, ExistingWorkPolicy.REPLACE)
            job.isSet -> {
                job.isSet = false
                scheduler.cancel(sessionId, WorkManagerRequestType.SPIRAL_OWED_END)
            }
        }
    }

    override suspend fun <T : Any> running(sessionId: SessionId, block: suspend () -> T): T? {
        mutex.withLock { jobs.getOrPut(sessionId, ::Job).isRunning = true }
        // After the one that runs, which would be stopped otherwise; one stopped already is put back by WorkManager, and replaced
        var policy = ExistingWorkPolicy.REPLACE
        try {
            if (isSignedOut(sessionId)) return null
            return block().also { policy = ExistingWorkPolicy.APPEND_OR_REPLACE }
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    // Asked again: a sign-out may be what stopped it, and nobody sets anything for that account any more
                    val job = jobs.remove(sessionId)
                    val next = job?.nextAtMs
                    if (next != null && !isSignedOut(sessionId)) jobs[sessionId] = Job(nextAtMs = next).apply { submit(sessionId, next, policy) }
                }
            }
        }
    }

    private suspend fun isSignedOut(sessionId: SessionId) = sessionStore.getSession(sessionId.value) == null

    private suspend fun Job.submit(sessionId: SessionId, atMs: Long, policy: ExistingWorkPolicy) {
        isSet = true
        scheduler.submit(OwedEndsRequestBuilder(sessionId, delayMs = (atMs - clock.now()).coerceAtLeast(0), policy = policy))
    }
}

/** It carries the account's ID only: what is owed is in the account's own text. */
data class OwedEndsRequestBuilder(
    val sessionId: SessionId,
    val delayMs: Long,
    val policy: ExistingWorkPolicy,
) : WorkManagerRequestBuilder {
    override suspend fun build(): Result<List<WorkManagerRequestWrapper>> = Result.success(listOf(WorkManagerRequestWrapper(request(), type())))

    fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<OwedEndsWorker>()
        .setInputData(workDataOf(OwedEndsWorker.SESSION_ID to sessionId.value))
        // Cancelled by it, with the session's other work, at a sign-out
        .addTag(workManagerTag(sessionId, WorkManagerRequestType.SPIRAL_OWED_END))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        .build()

    fun type() = WorkManagerWorkerType.Unique("spiral_owed_end-${sessionId.value}", policy)
}

/** [OwedEndsWorker]'s whole work: the account is opened, which has Rust look at what it owes, and what is sent then is waited for. */
internal suspend fun runOwedEnds(
    sessionId: SessionId,
    work: OwedEndsWork,
    clients: MatrixClientProvider,
    accounts: AccountsOwedEnds,
): Boolean = work.running(sessionId) {
    val client = clients.getOrRestore(sessionId).getOrElse {
        Timber.w("No client for the owed removals: %s", it.javaClass.simpleName)
        return@running false
    }
    accounts.of(client).look()
    true
} ?: true

@AssistedInject
class OwedEndsWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val work: OwedEndsWork,
    private val clients: MatrixClientProvider,
    private val accounts: AccountsOwedEnds,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(SESSION_ID)?.let(::SessionId) ?: return Result.failure()
        // Without a client Rust can't say when: WorkManager's own pause
        return if (runOwedEnds(sessionId, work, clients, accounts)) Result.success() else Result.retry()
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(OwedEndsWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<OwedEndsWorker>

    companion object {
        const val SESSION_ID = "session_id"
    }
}
