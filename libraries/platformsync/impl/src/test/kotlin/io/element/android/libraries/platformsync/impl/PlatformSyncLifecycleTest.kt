/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.platformsync.test.FakePlatformSyncEngine
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class PlatformSyncLifecycleTest {
    private val engine = FakePlatformSyncEngine()
    private val foreground = FakeAppForegroundStateService()
    private val handles = MutableStateFlow(WIFI)
    private val network = FakeNetworkMonitor()
    private val defaultNetwork = object : DefaultNetwork {
        override val handles = this@PlatformSyncLifecycleTest.handles
    }
    private lateinit var locale: Locale

    @Before
    fun setUp() {
        locale = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("uk-UA"))
    }

    @After
    fun tearDown() = Locale.setDefault(locale)

    @Test
    fun `it starts in the app's language with the screens, once`() = runTest {
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        lifecycle.onSessionStarted()
        runCurrent()
        assertThat(engine.calls.take(2)).containsExactly("language(uk-UA)", "start").inOrder()
        assertThat(engine.calls.count { it.startsWith("start") }).isEqualTo(1)
    }

    @Test
    fun `screens made in the background open nothing until the foreground`() = runTest {
        foreground.givenIsInForeground(false)
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        runCurrent()
        foreground.givenIsInForeground(true)
        runCurrent()
        foreground.givenIsInForeground(false)
        runCurrent()
        assertThat(engine.calls)
            .containsExactly("language(uk-UA)", "start(background)", "foreground(false)", "foreground(true)", "foreground(false)")
            .inOrder()
    }

    @Test
    fun `a foreground that comes between the start and its collection is told`() = runTest {
        foreground.givenIsInForeground(false)
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        // A cold start's ON_START, before the collection has begun.
        foreground.givenIsInForeground(true)
        runCurrent()
        assertThat(engine.calls).containsExactly("language(uk-UA)", "start(background)", "foreground(true)").inOrder()
    }

    @Test
    fun `the network back ends a wait, a loss says nothing`() = runTest {
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        runCurrent()
        engine.calls.clear()
        network.connectivity.value = NetworkStatus.Disconnected
        runCurrent()
        network.connectivity.value = NetworkStatus.Connected
        runCurrent()
        assertThat(engine.calls).containsExactly("retry")
    }

    @Test
    fun `the network that is there as it starts isn't told, or each start would open its stream twice`() = runTest {
        createLifecycle().onSessionStarted()
        runCurrent()
        assertThat(engine.calls).doesNotContain("retry")
    }

    @Test
    fun `another network that takes over with no gap is told`() = runTest {
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        runCurrent()
        engine.calls.clear()
        handles.value = MOBILE
        runCurrent()
        assertThat(engine.calls).containsExactly("retry")
    }

    @Test
    fun `another network that took over while it was stopped is told at the next start`() = runTest {
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        runCurrent()
        lifecycle.onSessionEnded()
        handles.value = MOBILE
        runCurrent()
        engine.calls.clear()
        lifecycle.onSessionStarted()
        runCurrent()
        assertThat(engine.calls.count { it == "retry" }).isEqualTo(1)
    }

    @Test
    fun `the end of the screens stops it and nothing is told after, and a start resumes`() = runTest {
        val lifecycle = createLifecycle()
        lifecycle.onSessionStarted()
        runCurrent()
        engine.calls.clear()
        lifecycle.onSessionEnded()
        lifecycle.onSessionEnded()
        foreground.givenIsInForeground(false)
        network.connectivity.value = NetworkStatus.Disconnected
        network.connectivity.value = NetworkStatus.Connected
        runCurrent()
        handles.value = MOBILE
        runCurrent()
        assertThat(engine.calls).containsExactly("stop")

        lifecycle.onSessionStarted()
        runCurrent()
        assertThat(engine.calls.drop(1).take(2)).containsExactly("language(uk-UA)", "start(background)").inOrder()
    }

    @Test
    fun `an account whose server has no platform starts nothing`() = runTest {
        val lifecycle = createLifecycle(platformUrl = null)
        lifecycle.onSessionStarted()
        runCurrent()
        lifecycle.onSessionEnded()
        assertThat(engine.calls).isEmpty()
    }

    // Hardening 6b: each session graph, made anew with an activity the system recreates, made a lifecycle of its own, which stopped the
    // stream at the old graph's end and opened it again at the new one's
    @Test
    fun `the session graphs made over one client get the one lifecycle, another client its own`() = runTest {
        val lifecycles = PlatformSyncLifecycles()
        val client = FakeMatrixClient(sessionCoroutineScope = backgroundScope)
        fun TestScope.ofAGraph(client: FakeMatrixClient) = PlatformSyncBindingContainer.providesPlatformSyncLifecycle(
            lifecycles = lifecycles,
            matrixClient = client,
            sessionCoroutineScope = backgroundScope,
            dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = false),
            engine = engine,
            address = { "https://spiral.md/" },
            appForegroundStateService = foreground,
            networkMonitor = network,
            defaultNetwork = defaultNetwork,
        )

        val first = ofAGraph(client)
        assertThat(ofAGraph(client)).isSameInstanceAs(first)
        assertThat(ofAGraph(FakeMatrixClient(sessionCoroutineScope = backgroundScope))).isNotSameInstanceAs(first)
    }

    private fun TestScope.createLifecycle(
        sessionScope: CoroutineScope = backgroundScope,
        platformUrl: String? = "https://spiral.md/",
    ) = PlatformSyncLifecycle(
        sessionCoroutineScope = sessionScope,
        // Queued, as on a device: a launch runs after the call that made it.
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = false),
        engine = engine,
        address = { platformUrl },
        appForegroundStateService = foreground,
        networkMonitor = network,
        defaultNetwork = defaultNetwork,
    )

    private companion object {
        const val WIFI = 1L
        const val MOBILE = 2L
    }
}
