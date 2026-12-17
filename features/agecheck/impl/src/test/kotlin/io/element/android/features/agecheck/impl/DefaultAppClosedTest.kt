/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.api.AppClosedState
import io.element.android.features.agecheck.api.isClosed
import io.element.android.features.agecheck.api.whileOpen
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.agecheck.test.aClosedApp
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAppClosedTest {
    private val refused = SpiralAgeRecord.Closed(SpiralAgeClosedReason.Refused)

    @Test
    fun `a phone that keeps a closed reason is closed from the first answer`() = runTest {
        val appClosed = DefaultAppClosed(InMemoryAgeRecordStore(refused), backgroundScope)
        assertThat(appClosed.state.value).isNull()
        assertThat(appClosed.isClosed()).isTrue()
        assertThat((appClosed.state.value as AppClosedState.Closed).reason).isEqualTo(SpiralAgeClosedReason.Refused)
    }

    @Test
    fun `an adult or nothing kept is open, and only another record changes it`() = runTest {
        val records = InMemoryAgeRecordStore()
        val appClosed = DefaultAppClosed(records, backgroundScope)
        assertThat(appClosed.isClosed()).isFalse()
        records.keep(SpiralAgeRecord.Adult(checkedOn = 1, revision = 1))
        runCurrent()
        assertThat(appClosed.isClosed()).isFalse()
        records.keep(refused)
        runCurrent()
        assertThat(appClosed.isClosed()).isTrue()
        records.keep(null)
        runCurrent()
        assertThat(appClosed.isClosed()).isFalse()
    }

    @Test
    fun `closing takes down what is shown and looks at the registrations, and opening looks again`() = runTest {
        val appClosed = FakeAppClosed(initial = null)
        val notifications = mockk<NotificationManagerCompat>(relaxed = true)
        val checkNow = lambdaRecorder<Unit> { }
        val effects = AppClosedEffects(appClosed, notifications, { checkNow() }, backgroundScope)
        effects.start()
        effects.start()
        appClosed.open()
        runCurrent()
        checkNow.assertions().isNeverCalled()
        verify(exactly = 0) { notifications.cancelAll() }
        appClosed.close()
        runCurrent()
        checkNow.assertions().isCalledOnce()
        verify(exactly = 1) { notifications.cancelAll() }
        appClosed.close(SpiralAgeClosedReason.NotShared)
        runCurrent()
        checkNow.assertions().isCalledOnce()
        appClosed.open()
        runCurrent()
        checkNow.assertions().isCalledExactly(2)
        verify(exactly = 1) { notifications.cancelAll() }
    }

    @Test
    fun `whoever waited when the app closed is stopped, and nothing happens once it opens`() = runTest {
        val appClosed = FakeAppClosed()
        val done = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val waiting = launch {
            appClosed.whileOpen {
                gate.await()
                done += "opened a chat"
            }
        }
        runCurrent()
        appClosed.close()
        runCurrent()
        assertThat(waiting.isCompleted).isTrue()
        appClosed.open()
        gate.complete(Unit)
        runCurrent()
        assertThat(done).isEmpty()
        aClosedApp().whileOpen { done += "never" }
        assertThat(done).isEmpty()
        appClosed.whileOpen { done += "goes on" }
        assertThat(done).containsExactly("goes on")
    }
}
