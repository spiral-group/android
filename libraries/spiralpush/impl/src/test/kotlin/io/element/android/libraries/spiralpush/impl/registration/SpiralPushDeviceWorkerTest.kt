/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.google.common.util.concurrent.ListenableFuture
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SpiralPushDeviceWorkerTest : RobolectricTest() {
    @Test
    fun `the rule's outcome decides whether to try again`() = runTest {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID)
        for ((outcome, expected) in listOf(
            SpiralPushDevices.Outcome.Done to ListenableWorker.Result.success(),
            SpiralPushDevices.Outcome.GiveUp to ListenableWorker.Result.success(),
            SpiralPushDevices.Outcome.Retry to ListenableWorker.Result.retry(),
        )) {
            assertThat(createWorker(client = client, outcome = outcome).doWork()).isEqualTo(expected)
        }
    }

    @Test
    fun `a session signed out meanwhile is done with`() = runTest {
        var reconciled = false
        val worker = createWorker(client = FakeMatrixClient(), signedIn = false, onReconcile = { reconciled = true })
        assertThat(worker.doWork()).isEqualTo(ListenableWorker.Result.success())
        assertThat(reconciled).isFalse()
    }

    @Test
    fun `no client yet is tried again`() = runTest {
        assertThat(createWorker(client = null).doWork()).isEqualTo(ListenableWorker.Result.retry())
    }

    @Test
    fun `no session id is a failure`() = runTest {
        assertThat(createWorker(client = FakeMatrixClient(), input = null).doWork()).isEqualTo(ListenableWorker.Result.failure())
    }

    @Test
    fun `the request carries the session only and is replaced by the next`() = runTest {
        val wrapper = DefaultSpiralPushDeviceRequestBuilder(A_SESSION_ID).build().getOrThrow().single()
        assertThat(wrapper.request.workSpec.input.keyValueMap).containsExactly(SpiralPushDeviceWorker.SESSION_ID, A_SESSION_ID.value)
        assertThat(wrapper.request.tags).contains("spiral_push_device-${A_SESSION_ID.value}")
        assertThat(wrapper.type).isEqualTo(
            io.element.android.libraries.workmanager.api.WorkManagerWorkerType.Unique(
                "spiral_push_device-${A_SESSION_ID.value}",
                androidx.work.ExistingWorkPolicy.REPLACE,
            )
        )
        assertThat(wrapper.request.workSpec.constraints.requiredNetworkType).isEqualTo(androidx.work.NetworkType.CONNECTED)
    }

    private fun TestScope.createWorker(
        client: MatrixClient?,
        input: String? = A_SESSION_ID.value,
        signedIn: Boolean = true,
        outcome: SpiralPushDevices.Outcome = SpiralPushDevices.Outcome.Done,
        onReconcile: () -> Unit = {},
    ) = SpiralPushDeviceWorker(
        params = WorkerParameters(
            UUID.randomUUID(),
            input?.let { workDataOf(SpiralPushDeviceWorker.SESSION_ID to it) } ?: Data.EMPTY,
            emptySet(),
            WorkerParameters.RuntimeExtras(),
            0,
            0,
            Executors.newSingleThreadExecutor(),
            backgroundScope.coroutineContext,
            WorkManagerTaskExecutor(Executors.newSingleThreadExecutor()),
            MetroWorkerFactory(emptyMap()),
            { _, _, _ -> NoListenableFuture() },
            { _, _, _ -> NoListenableFuture() },
        ),
        context = InstrumentationRegistry.getInstrumentation().context,
        sessionStore = InMemorySessionStore(if (signedIn) listOf(aSessionData(sessionId = A_SESSION_ID.value)) else emptyList()),
        matrixClientProvider = FakeMatrixClientProvider(getClient = { client?.let { Result.success(it) } ?: Result.failure(IllegalStateException()) }),
        spiralPushDevices = FakeSpiralPushDevices(reconcileOnceResult = {
            onReconcile()
            outcome
        }),
    )
}

private class NoListenableFuture<T> : ListenableFuture<T> {
    override fun addListener(listener: Runnable, executor: Executor) = Unit
    override fun cancel(mayInterruptIfRunning: Boolean): Boolean = true
    override fun get(): T? = null
    override fun get(timeout: Long, unit: TimeUnit?): T? = null
    override fun isCancelled(): Boolean = false
    override fun isDone(): Boolean = false
}
