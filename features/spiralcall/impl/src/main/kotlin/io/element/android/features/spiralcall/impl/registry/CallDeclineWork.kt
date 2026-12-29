/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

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
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.workmanager.api.WorkManagerRequestBuilder
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerRequestWrapper
import io.element.android.libraries.workmanager.api.WorkManagerScheduler
import io.element.android.libraries.workmanager.api.WorkManagerWorkerType
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import io.element.android.libraries.workmanager.api.workManagerTag

@ContributesBinding(AppScope::class)
class DefaultDeclineWork(
    private val scheduler: WorkManagerScheduler,
) : DeclineWork {
    override suspend fun enqueue(request: DeclineRequest) {
        scheduler.submit(CallDeclineRequestBuilder(request))
    }
}

/**
 * One run per ring event, expedited (K1–K3 § 6.3 row 5): the decline is worth something only while the caller still rings, so the job
 * carries its ring's server time and the end of its window, and keeps trying only within it (1.0.5).
 */
class CallDeclineRequestBuilder(
    private val request: DeclineRequest,
) : WorkManagerRequestBuilder {
    override suspend fun build(): Result<List<WorkManagerRequestWrapper>> = Result.success(listOf(WorkManagerRequestWrapper(request(), type())))

    fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<CallDeclineWorker>()
        .setInputData(workDataOf(
            CallDeclineWorker.SESSION_ID to request.sessionId.value,
            CallDeclineWorker.ROOM_ID to request.roomId.value,
            CallDeclineWorker.EVENT_ID to request.eventId.value,
            CallDeclineWorker.RING_TIMESTAMP to request.ringTimestamp,
            CallDeclineWorker.DEADLINE_ELAPSED_MS to request.deadlineElapsedMs,
            // For Rust's ring state only; the job is cancelled at a sign-out, and WorkManager prunes a finished job's record after about a day
            CallDeclineWorker.CALLER_ID to request.callerId?.value,
        ))
        // Cancelled with the session's other work at a sign-out
        .addTag(workManagerTag(request.sessionId, WorkManagerRequestType.SPIRAL_CALL_DECLINE))
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .build()

    fun type() = WorkManagerWorkerType.Unique("spiral-call-decline-${request.eventId.value}", ExistingWorkPolicy.KEEP)
}

/** The worker's whole work: the decline, tried again within its ring's window; success whatever came of it. Malformed input sends nothing. */
internal suspend fun runCallDecline(input: Data, send: suspend (DeclineRequest) -> DeclineEnd): ListenableWorker.Result {
    declineRequestOf(input)?.let { send(it) }
    return ListenableWorker.Result.success()
}

/** [CallDeclineWorker]'s run: a job's decline, checked before its first try ([CallDeclines.sendParked]). */
internal suspend fun runParkedCallDecline(input: Data, declines: CallDeclines): ListenableWorker.Result = runCallDecline(input, declines::sendParked)

private fun declineRequestOf(input: Data): DeclineRequest? {
    // 0 is a ring whose server time wasn't known any more (sent once, never again: `CallDeclines`); below 0 is no time at all
    val ringTimestamp = input.getLong(CallDeclineWorker.RING_TIMESTAMP, -1).takeIf { it >= 0 } ?: return null
    val deadline = input.getLong(CallDeclineWorker.DEADLINE_ELAPSED_MS, -1).takeIf { it >= 0 } ?: return null
    return DeclineRequest(
        sessionId = input.getString(CallDeclineWorker.SESSION_ID)?.let(::SessionId) ?: return null,
        roomId = input.getString(CallDeclineWorker.ROOM_ID)?.let(::RoomId) ?: return null,
        eventId = input.getString(CallDeclineWorker.EVENT_ID)?.let(::EventId) ?: return null,
        ringTimestamp = ringTimestamp,
        deadlineElapsedMs = deadline,
        callerId = input.getString(CallDeclineWorker.CALLER_ID)?.let(::UserId),
    )
}

@AssistedInject
class CallDeclineWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val declines: CallDeclines,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runParkedCallDecline(inputData, declines)

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(CallDeclineWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<CallDeclineWorker>

    companion object {
        const val SESSION_ID = "session_id"
        const val ROOM_ID = "room_id"
        const val EVENT_ID = "event_id"
        const val RING_TIMESTAMP = "ring_timestamp"
        const val DEADLINE_ELAPSED_MS = "deadline_elapsed_ms"
        const val CALLER_ID = "caller_id"
    }
}
