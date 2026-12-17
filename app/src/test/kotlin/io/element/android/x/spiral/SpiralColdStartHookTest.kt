/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.app.Activity
import android.app.UiModeManager
import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.spiral.SpiralSessionPrewarm
import io.element.android.compound.theme.Theme
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlin.coroutines.ContinuationInterceptor

/** What a cold start begins as the activity is created (cold-start-research.md § 5 rows 4 and 5). */
@OptIn(ExperimentalCoroutinesApi::class)
class SpiralColdStartHookTest : RobolectricTest() {
    @Test
    fun `the activity's start restores the latest session on the app's scope off the main thread, and starts the theme sync`() = runTest {
        // The test's own threads, told apart by the dispatcher each restore runs on
        val io = StandardTestDispatcher(testScheduler, name = "io")
        val main = StandardTestDispatcher(testScheduler, name = "main")
        val dispatchers = CoroutineDispatchers(io = io, computation = main, main = main)
        val restoredOn = mutableListOf<Pair<SessionId, ContinuationInterceptor?>>()
        val prewarm = SpiralSessionPrewarm(
            sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = true))),
            matrixClientProvider = object : MatrixClientProvider by FakeMatrixClientProvider() {
                override suspend fun getOrRestore(sessionId: SessionId): Result<MatrixClient> {
                    restoredOn += sessionId to currentCoroutineContext()[ContinuationInterceptor]
                    return Result.success(FakeMatrixClient())
                }
            },
        )
        val application = RuntimeEnvironment.getApplication()
        val sync = SpiralNightModeSync(backgroundScope, InMemoryAppPreferencesStore(theme = Theme.Dark.name), application, dispatchers)
        val hook = SpiralColdStartHook(backgroundScope, prewarm, sync, dispatchers)
        hook.onAppStartup(Robolectric.buildActivity(Activity::class.java).get())
        runCurrent()
        assertThat(restoredOn).containsExactly(A_SESSION_ID to io)
        val uiModeManager = application.getSystemService(UiModeManager::class.java)
        assertThat(shadowOf(uiModeManager).applicationNightMode).isEqualTo(UiModeManager.MODE_NIGHT_YES)
    }
}
