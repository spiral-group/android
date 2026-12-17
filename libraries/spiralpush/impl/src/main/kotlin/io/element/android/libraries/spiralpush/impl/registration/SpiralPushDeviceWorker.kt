/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import timber.log.Timber

/** Applies the registry's rule for one session in the background. Every step is idempotent, so a replaced run does no harm. */
@AssistedInject
class SpiralPushDeviceWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val sessionStore: SessionStore,
    private val matrixClientProvider: MatrixClientProvider,
    private val spiralPushDevices: SpiralPushDevices,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(SESSION_ID)?.let(::SessionId) ?: return Result.failure()
        // Signed out meanwhile: the session's rows went with its sign-out, or stay until FCM rejects the key
        if (sessionStore.getSession(sessionId.value) == null) return Result.success()
        val client = matrixClientProvider.getOrRestore(sessionId).getOrElse {
            Timber.w("No client for the push registry: ${it.javaClass.simpleName}")
            return Result.retry()
        }
        return when (spiralPushDevices.reconcileOnce(client)) {
            SpiralPushDevices.Outcome.Retry -> Result.retry()
            SpiralPushDevices.Outcome.Done, SpiralPushDevices.Outcome.GiveUp -> Result.success()
        }
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(SpiralPushDeviceWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<SpiralPushDeviceWorker>

    companion object {
        const val SESSION_ID = "session_id"
    }
}
