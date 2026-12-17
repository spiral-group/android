/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.workmanager.api.WorkManagerRequestBuilder
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerRequestWrapper
import io.element.android.libraries.workmanager.api.WorkManagerWorkerType
import io.element.android.libraries.workmanager.api.workManagerTag
import java.util.concurrent.TimeUnit

/**
 * The registry's rule, again, once there is a network (A13 § 5.4): one unique request per session, replaced by the next, tried
 * with a growing pause up to WorkManager's ceiling and never given up. It carries the session's id only, never a key.
 */
interface SpiralPushDeviceRequestBuilder : WorkManagerRequestBuilder {
    fun interface Factory {
        fun create(sessionId: SessionId): WorkManagerRequestBuilder
    }
}

@AssistedInject
class DefaultSpiralPushDeviceRequestBuilder(
    @Assisted private val sessionId: SessionId,
) : SpiralPushDeviceRequestBuilder {
    @AssistedFactory
    @ContributesBinding(AppScope::class)
    interface Factory : SpiralPushDeviceRequestBuilder.Factory {
        override fun create(sessionId: SessionId): DefaultSpiralPushDeviceRequestBuilder
    }

    override suspend fun build(): Result<List<WorkManagerRequestWrapper>> {
        val request = OneTimeWorkRequestBuilder<SpiralPushDeviceWorker>()
            .setInputData(workDataOf(SpiralPushDeviceWorker.SESSION_ID to sessionId.value))
            // Cancelled by tag, with the session's other work (C13)
            .addTag(workManagerTag(sessionId, WorkManagerRequestType.SPIRAL_PUSH_DEVICE))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        val type = WorkManagerWorkerType.Unique("spiral_push_device-${sessionId.value}", ExistingWorkPolicy.REPLACE)
        return Result.success(listOf(WorkManagerRequestWrapper(request, type)))
    }

    companion object {
        const val BACKOFF_SECONDS = 30L
    }
}
