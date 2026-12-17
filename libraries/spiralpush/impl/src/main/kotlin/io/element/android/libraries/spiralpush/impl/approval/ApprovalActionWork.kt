/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.workmanager.api.WorkManagerRequestBuilder
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerRequestWrapper
import io.element.android.libraries.workmanager.api.WorkManagerScheduler
import io.element.android.libraries.workmanager.api.WorkManagerWorkerType
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import io.element.android.libraries.workmanager.api.workManagerTag
import timber.log.Timber

/** Asks for the run of a card's tap. */
fun interface ApprovalActionWork {
    suspend fun enqueue(sessionId: SessionId, approvalId: String)
}

@ContributesBinding(AppScope::class)
class DefaultApprovalActionWork(
    private val scheduler: WorkManagerScheduler,
) : ApprovalActionWork {
    override suspend fun enqueue(sessionId: SessionId, approvalId: String) {
        scheduler.submit(ApprovalActionRequestBuilder(sessionId, approvalId))
    }
}

/**
 * One unique run per card (W5 § 11.2). KEEP: replacing a run would cancel a request on the wire, whose decision may be recorded; the
 * run reads the newest tap from the store, so it never sends a superseded one. No network constraint and no backoff: either would hold
 * an Approve silently and send it hours later. Offline, it fails at once and says so.
 */
class ApprovalActionRequestBuilder(
    private val sessionId: SessionId,
    private val approvalId: String,
) : WorkManagerRequestBuilder {
    override suspend fun build(): Result<List<WorkManagerRequestWrapper>> = Result.success(listOf(WorkManagerRequestWrapper(request(), type())))

    fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<ApprovalActionWorker>()
        // Ids only: the decision is read from the store
        .setInputData(workDataOf(ApprovalActionWorker.SESSION_ID to sessionId.value, ApprovalActionWorker.APPROVAL_ID to approvalId))
        // Cancelled with the session's other work at a sign-out
        .addTag(workManagerTag(sessionId, WorkManagerRequestType.SPIRAL_APPROVAL_ACTION))
        // Android 12+ only, where expedited work needs no foreground notification
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .build()

    fun type() = WorkManagerWorkerType.Unique("spiral-approval-${sessionId.value}-$approvalId", ExistingWorkPolicy.KEEP)
}

/**
 * The worker's whole work: the run of the tap its input names, and success whatever came of it, a failure too. Never a retry: a second
 * request is the person's own tap (W5 § 11.2, AD49).
 */
internal suspend fun runApprovalAction(input: Data, run: suspend (SessionId, String) -> Unit): ListenableWorker.Result {
    val sessionId = input.getString(ApprovalActionWorker.SESSION_ID)?.let(::SessionId)
    val approvalId = input.getString(ApprovalActionWorker.APPROVAL_ID)
    if (sessionId != null && approvalId != null) {
        runCatchingExceptions { run(sessionId, approvalId) }
            .onFailure { Timber.tag(TAG).e("Approval $approvalId's run failed: ${it.javaClass.simpleName}") }
    }
    return ListenableWorker.Result.success()
}

/** Runs a card's tap. Never asks WorkManager to try again: a second request is the person's own tap (W5 § 11.2, AD49). */
@AssistedInject
class ApprovalActionWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val runner: ApprovalActionRunner,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runApprovalAction(inputData, runner::run)

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(ApprovalActionWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<ApprovalActionWorker>

    companion object {
        const val SESSION_ID = "session_id"
        const val APPROVAL_ID = "approval_id"
    }
}
