/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import android.app.Activity
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralpush.impl.notifications.createSpiralNotificationPresenter
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

class SpiralPushStartupHookTest : RobolectricTest() {
    @Test
    fun `the hook only starts the channels' creation, which the main thread doesn't wait for`() = runTest {
        val release = CompletableDeferred<Unit>()
        var started = 0
        var finished = 0
        var watchers = 0
        var reporters = 0
        val sessionObserver = FakeSessionObserver()
        val presenter = createSpiralNotificationPresenter(RuntimeEnvironment.getApplication(), sessionObserver)
        val hook = SpiralPushStartupHook(
            appCoroutineScope = backgroundScope,
            spiralNotificationChannels = {
                started++
                release.await()
                finished++
            },
            spiralPushStateWatcher = { watchers++ },
            approvalActionReporter = { reporters++ },
            spiralNotificationPresenter = presenter,
        )

        // Returns although the creation can't end: MainActivity calls it on the main thread
        hook.onAppStartup(Robolectric.buildActivity(Activity::class.java).get())
        runCurrent()
        assertThat(started).isEqualTo(1)
        assertThat(finished).isEqualTo(0)
        assertThat(watchers).isEqualTo(1)
        assertThat(reporters).isEqualTo(1)

        release.complete(Unit)
        runCurrent()
        assertThat(finished).isEqualTo(1)
        // The direct notifications go with their account's sign-out, also when no push came in this process
        assertThat(sessionObserver.listeners).contains(presenter)
    }
}
