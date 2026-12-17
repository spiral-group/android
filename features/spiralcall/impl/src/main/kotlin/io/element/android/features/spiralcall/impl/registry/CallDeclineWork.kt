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
    override suspend fun enqueue(sessionId: SessionId, roomId: RoomId, eventId: EventId) {
        scheduler.submit(CallDeclineRequestBuilder(sessionId, roomId, eventId))
    }
}

/** One run per ring event, expedited (K1–K3 § 6.3 row 5): the decline is worth something only while the caller still rings. */
class CallDeclineRequestBuilder(
    private val sessionId: SessionId,
    private val roomId: RoomId,
    private val eventId: EventId,
) : WorkManagerRequestBuilder {
    override suspend fun build(): Result<List<WorkManagerRequestWrapper>> = Result.success(listOf(WorkManagerRequestWrapper(request(), type())))

    fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<CallDeclineWorker>()
        .setInputData(workDataOf(
            CallDeclineWorker.SESSION_ID to sessionId.value,
            CallDeclineWorker.ROOM_ID to roomId.value,
            CallDeclineWorker.EVENT_ID to eventId.value
        ))
        // Cancelled with the session's other work at a sign-out
        .addTag(workManagerTag(sessionId, WorkManagerRequestType.SPIRAL_CALL_DECLINE))
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .build()

    fun type() = WorkManagerWorkerType.Unique("spiral-call-decline-${eventId.value}", ExistingWorkPolicy.KEEP)
}

/** The worker's whole work: one more try, then success whatever came of it; a ring over by now needs no decline. */
internal suspend fun runCallDecline(input: Data, decline: suspend (SessionId, RoomId, EventId) -> Boolean): ListenableWorker.Result {
    val sessionId = input.getString(CallDeclineWorker.SESSION_ID)?.let(::SessionId)
    val roomId = input.getString(CallDeclineWorker.ROOM_ID)?.let(::RoomId)
    val eventId = input.getString(CallDeclineWorker.EVENT_ID)?.let(::EventId)
    if (sessionId != null && roomId != null && eventId != null) decline(sessionId, roomId, eventId)
    return ListenableWorker.Result.success()
}

@AssistedInject
class CallDeclineWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val rooms: CallRooms,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runCallDecline(inputData, rooms::decline)

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(CallDeclineWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<CallDeclineWorker>

    companion object {
        const val SESSION_ID = "session_id"
        const val ROOM_ID = "room_id"
        const val EVENT_ID = "event_id"
    }
}
