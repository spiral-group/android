/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.play

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostBridge
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.libraries.spiralrules.posts.SpiralWebViewPackage
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows

/** W9 § 8.2: the phone's verdict, from what the main process sees and `:posts`' word, without binding `:posts`. */
@RunWith(AndroidJUnit4::class)
class DefaultSpiralPostPlayabilityTest {
    private val google = "com.google.android.webview"

    private class FakeWebViewPackageSource(override val sdk: Int, var answer: () -> SpiralWebViewPackage) : WebViewPackageSource {
        var reads = 0

        override fun read(): SpiralWebViewPackage {
            reads++
            return answer()
        }
    }

    private val foreground = FakeAppForegroundStateService(initialForegroundValue = true)

    private fun TestScope.playability(source: WebViewPackageSource): Pair<DefaultSpiralPostPlayability, SpiralPostsConnection> {
        val connection = SpiralPostsConnection(
            context = ApplicationProvider.getApplicationContext<Context>(),
            scope = backgroundScope,
            bridge = FakeSpiralPostBridge(),
            dispatchers = testCoroutineDispatchers(),
        )
        return DefaultSpiralPostPlayability(connection, foreground, source, backgroundScope) to connection
    }

    private fun installed(name: String?, version: String?) = { SpiralWebViewPackage(name, version) }

    @Test
    fun `below Android 14 every post is the card, the package isn't asked, and posts aren't bound`() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeWebViewPackageSource(33, installed(google, "157.0.8103.50"))
        val (sut, connection) = playability(source)
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.PhoneCannotPlay)
        assertThat(source.reads).isEqualTo(0)
        // Binding is the player's (I3d), not the card's
        assertThat(connection.relay.state.value).isEqualTo(SpiralPostsRelay.State.Off)
    }

    @Test
    fun `an old WebView offers its own package's update`() = runTest(UnconfinedTestDispatcher()) {
        val (sut, _) = playability(FakeWebViewPackageSource(35, installed("com.android.webview", "120.0.6099.230")))
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate("com.android.webview"))
    }

    @Test
    fun `back from the store with the WebView updated, the card lets posts play without a restart`() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeWebViewPackageSource(34, installed(google, "120.0.6099.230"))
        val (sut, _) = playability(source)
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate(google))
        // Update tapped: the app goes to the store, the WebView is replaced, the person comes back
        foreground.givenIsInForeground(false)
        source.answer = installed(google, "157.0.8103.50")
        foreground.givenIsInForeground(true)
        assertThat(sut.phone.value).isNull()
    }

    @Test
    fun `a disabled WebView, named by no package, offers Google's`() = runTest(UnconfinedTestDispatcher()) {
        val (sut, _) = playability(FakeWebViewPackageSource(34, installed(null, null)))
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate(google))
    }

    @Test
    fun `a read that throws is not «no WebView», it keeps what was known, else leaves the WebView to posts`() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeWebViewPackageSource(34) { error("the update service is gone") }
        val (sut, connection) = playability(source)
        assertThat(sut.phone.value).isNull()
        connection.relay.onReady(SpiralPostsReady(isLive = false, why = "webview lacks MUTE_AUDIO", webViewVersion = "", isWebViewRefused = true))
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate(google))
        // Known old, then a failed read on the way back: still old
        val old = FakeWebViewPackageSource(34, installed(google, "120.0"))
        val (other, _) = playability(old)
        old.answer = { error("gone") }
        foreground.givenIsInForeground(false)
        foreground.givenIsInForeground(true)
        assertThat(old.reads).isEqualTo(2)
        assertThat(other.phone.value).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate(google))
    }

    @Test
    fun `a phone that passes waits for posts' own word, and follows it`() = runTest(UnconfinedTestDispatcher()) {
        val (sut, connection) = playability(FakeWebViewPackageSource(35, installed(google, "157.0.8103.50")))
        assertThat(sut.phone.value).isNull()
        connection.relay.onReady(SpiralPostsReady(isLive = false, why = "webview lacks MUTE_AUDIO", webViewVersion = "157", isWebViewRefused = true))
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate(google))
        // A refusal for good no update helps
        connection.relay.onReady(SpiralPostsReady(isLive = false, why = "probe: an inet socket opened", webViewVersion = "157", isWebViewRefused = false))
        assertThat(sut.phone.value).isEqualTo(SpiralPostFallback.PhoneCannotPlay)
        // A failure a moment may cure (the proxy, a refused bind) says nothing against the phone: its posts say try again
        val transient =
            SpiralPostsReady(isLive = false, why = "proxy: IllegalStateException", webViewVersion = "157", isWebViewRefused = false, isTransient = true)
        connection.relay.onReady(transient)
        assertThat(sut.phone.value).isNull()
        // `:posts` died and is coming back: not known again until it says
        connection.relay.onProcessDied()
        assertThat(sut.phone.value).isNull()
        connection.relay.onReady(SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false))
        assertThat(sut.phone.value).isNull()
    }

    @Test
    fun `back from the store with the WebView updated, a posts process that refused the old one judges the new one`() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeWebViewPackageSource(34, installed(google, "157.0.8103.50"))
        val (_, connection) = playability(source)
        // A timeline with posts binds posts, which refuses this WebView before loading it
        connection.connect()
        val refused = SpiralPostsRelay.State.NotLive("webview lacks MUTE_AUDIO", isWebViewRefused = true, webViewVersion = "157.0.8103.50")
        connection.relay.onReady(SpiralPostsReady(isLive = false, why = "webview lacks MUTE_AUDIO", webViewVersion = "157.0.8103.50", isWebViewRefused = true))
        assertThat(connection.relay.state.value).isEqualTo(refused)
        // Back without an update: the same answer stands, posts isn't bound again
        foreground.givenIsInForeground(false)
        foreground.givenIsInForeground(true)
        assertThat(connection.relay.state.value).isEqualTo(refused)
        // Updated: posts is bound anew and judges again
        foreground.givenIsInForeground(false)
        source.answer = installed(google, "158.0.7000.1")
        foreground.givenIsInForeground(true)
        assertThat(connection.relay.state.value).isEqualTo(SpiralPostsRelay.State.Connecting)
        connection.disconnect()
    }

    @Test
    fun `a bind the system refuses is not «can't play», posts are bound again, backed off, and at once on Retry`() = runTest(UnconfinedTestDispatcher()) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).declareComponentUnbindable(ComponentName(app, SpiralPostsConnection.SERVICE_CLASS))
        val (sut, connection) = playability(FakeWebViewPackageSource(35, installed(google, "157.0.8103.50")))
        val refusedBinds = mutableListOf<Long>()
        backgroundScope.launch {
            connection.relay.state.collect { if ((it as? SpiralPostsRelay.State.NotLive)?.isTransient == true) refusedBinds += testScheduler.currentTime }
        }
        connection.connect()
        assertThat(refusedBinds).containsExactly(0L)
        assertThat(sut.phone.value).isNull()
        advanceTimeBy(1_999)
        assertThat(refusedBinds).hasSize(1)
        advanceTimeBy(2)
        assertThat(refusedBinds).containsExactly(0L, 2_000L).inOrder()
        // The reader's Retry doesn't wait the next 4 s
        connection.retryNow()
        assertThat(refusedBinds).containsExactly(0L, 2_000L, 2_001L).inOrder()
        // Nobody uses posts any more: no bind is tried again
        connection.disconnect()
        advanceTimeBy(120_000)
        assertThat(refusedBinds).hasSize(3)
    }

    @Test
    fun `in the background a refused bind isn't tried again until the app comes back`() = runTest(UnconfinedTestDispatcher()) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).declareComponentUnbindable(ComponentName(app, SpiralPostsConnection.SERVICE_CLASS))
        val (_, connection) = playability(FakeWebViewPackageSource(35, installed(google, "157.0.8103.50")))
        val refusedBinds = mutableListOf<Long>()
        backgroundScope.launch {
            connection.relay.state.collect { if ((it as? SpiralPostsRelay.State.NotLive)?.isTransient == true) refusedBinds += testScheduler.currentTime }
        }
        connection.connect()
        foreground.givenIsInForeground(false)
        advanceTimeBy(120_000)
        assertThat(refusedBinds).containsExactly(0L)
        // A bind made from inside the foreground's collector folds its states together: the last one seen is made another, so a
        // new refusal shows
        connection.relay.setConnecting()
        foreground.givenIsInForeground(true)
        assertThat(refusedBinds).containsExactly(0L, 120_000L).inOrder()
        connection.disconnect()
    }
}
