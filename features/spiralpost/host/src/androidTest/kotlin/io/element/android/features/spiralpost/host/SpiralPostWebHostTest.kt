/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.SurfaceControlViewHost
import android.webkit.WebSettings
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.process.SpiralPostAssets
import io.element.android.features.spiralpost.host.process.SpiralPostWebHost
import io.element.android.features.spiralpost.host.process.SpiralPostsMainThread
import io.element.android.features.spiralpost.host.process.SpiralPostsService
import io.element.android.libraries.matrix.impl.spiral.posts.RustSpiralPostBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/**
 * The posts host on a real WebView (W9 § 11.4; I3a plan L3), in this test's own process: its settings, the isolated world, the
 * theme, a renderer's death. Each WebView sits in a windowless `SurfaceControlViewHost`, as in `:posts`, so it lays out and paints.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostWebHostTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val windows = mutableListOf<SurfaceControlViewHost>()
    private val hosts = mutableListOf<SpiralPostWebHost>()
    private val bridge = RustSpiralPostBridge()

    private class Recorder : SpiralPostWebHost.Listener {
        val requests = mutableListOf<Triple<String, String, String>>()
        val gone = CompletableDeferred<SpiralGoneReason>()

        override fun onRequest(host: SpiralPostWebHost, id: String, method: String, args: String) {
            requests += Triple(id, method, args)
            host.reply(id, """{"ok":true,"data":null}""")
        }

        override fun onGone(host: SpiralPostWebHost, reason: SpiralGoneReason) {
            gone.complete(reason)
        }

        override fun onReaderAction(host: SpiralPostWebHost, action: Int, field: Rect?, isOnReaderFocus: Boolean) = Unit

        override fun onReaderMoveRefused(host: SpiralPostWebHost) = Unit

        override fun onReaderSight(host: SpiralPostWebHost, place: Rect) = Unit
    }

    private suspend fun host(slot: Int, isDark: Boolean = false, recorder: Recorder = Recorder()): SpiralPostWebHost = withContext(SpiralPostsMainThread) {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val displayContext = context.createDisplayContext(display)
        val window = SurfaceControlViewHost(displayContext, display, null as android.os.IBinder?)
        val root = FrameLayout(displayContext)
        val host = SpiralPostWebHost(
            SpiralPostsService.themed(displayContext, isDark),
            "spiral-post-test-$slot",
            SpiralPostAssets(context),
            bridge.shellPolicy(SpiralPostOrigins.SHELL_ORIGIN),
            recorder,
        )
        root.addView(host.view)
        window.setView(root, 400, 300)
        windows += window
        hosts += host
        assertThat(host.awaitShell(15.seconds)).isTrue()
        host
    }

    private suspend fun SpiralPostWebHost.page(script: String): String = withContext(SpiralPostsMainThread) {
        val answer = CompletableDeferred<String>()
        view.evaluateJavascript(script) { answer.complete(it) }
        withTimeout(5.seconds) { answer.await() }
    }

    /** Mounts [source] as a post granted [capabilities]; the shell's answer. */
    private suspend fun SpiralPostWebHost.mount(source: String, capabilities: String = "[]"): SpiralPostWebHost.CallResult? =
        withContext(SpiralPostsMainThread) {
            val digest = "ab".repeat(32)
            val document = bridge.artifactDocument(source.encodeToByteArray(), false, SpiralPostOrigins.artifactOrigin(digest), SpiralPostOrigins.SHELL_ORIGIN)
            val url = bytes.register(1, digest, source, document.html, document.csp)
            val request = """{"instanceId":"test","documentUrl":"$url","capabilities":$capabilities,"runtimeVersion":"1.3",""" +
                """"viewerId":"@me:test","language":"en","textScale":1.0}"""
            call("mount", request, 10.seconds)
        }

    @After
    fun tearDown() = runBlocking {
        withContext(SpiralPostsMainThread) {
            hosts.forEach { it.destroy() }
            windows.forEach { it.release() }
        }
    }

    @Test
    fun everyPostWebViewHasTheSettingsOfW9() = runBlocking {
        val host = host(0)
        withContext(SpiralPostsMainThread) {
            val settings = host.view.settings
            assertThat(settings.javaScriptEnabled).isTrue()
            assertThat(settings.blockNetworkLoads).isTrue()
            assertThat(settings.allowFileAccess).isFalse()
            assertThat(settings.allowContentAccess).isFalse()
            assertThat(settings.domStorageEnabled).isFalse()
            assertThat(settings.javaScriptCanOpenWindowsAutomatically).isFalse()
            assertThat(settings.mixedContentMode).isEqualTo(WebSettings.MIXED_CONTENT_NEVER_ALLOW)
            assertThat(settings.cacheMode).isEqualTo(WebSettings.LOAD_NO_CACHE)
            assertThat(settings.mediaPlaybackRequiresUserGesture).isTrue()
            assertThat(settings.supportMultipleWindows()).isTrue()
            assertThat(settings.supportZoom()).isFalse()
            assertThat(settings.textZoom).isEqualTo(100)
            assertThat(WebViewCompat.getProfile(host.view).name).isEqualTo("spiral-post-test-0")
        }
    }

    @Test
    fun theHostObjectLivesOnlyInTheIsolatedWorldOfTheShellsMainFrame() = runBlocking {
        val recorder = Recorder()
        val host = host(0, recorder = recorder)
        // The shell's page world never sees it, though the relay's status calls cross it fine (awaitShell)
        assertThat(host.page("typeof window.spiralHost")).isEqualTo("\"undefined\"")
        assertThat(host.page("typeof window.__spiralShell")).isEqualTo("\"object\"")
        val probe = """
            export default function App() {
              const top = (() => { try { return typeof window.top.spiralHost; } catch (e) { return "blocked"; } })();
              const report = typeof window.spiralHost + "|" + top;
              const body = { method: "time.read", args: "{}", userActivation: false };
              document.dispatchEvent(new CustomEvent("spiral-host-request", { detail: { id: "frame-1", body } }));
              const port = globalThis.__spiralPort;
              port && port.postMessage({ id: "probe-1", method: "spike.report", args: { report }, userActivation: false });
              return <div>{report}</div>;
            }
        """.trimIndent()
        assertThat(host.mount(probe, """["spike.report"]""")).isInstanceOf(SpiralPostWebHost.CallResult.Ok::class.java)
        withTimeout(10.seconds) { while (recorder.requests.none { it.second == "spike.report" }) kotlinx.coroutines.delay(100) }
        val report = recorder.requests.first { it.second == "spike.report" }.third
        assertThat(report).contains("undefined|blocked")
        // The frame's own event reaches no relay: it runs in the main frame only
        assertThat(recorder.requests.map { it.first }).doesNotContain("frame-1")
    }

    @Test
    fun theShellFollowsTheSlotsTheme() = runBlocking {
        val query = "matchMedia('(prefers-color-scheme: dark)').matches"
        assertThat(host(0, isDark = true).page(query)).isEqualTo("true")
        assertThat(host(1, isDark = false).page(query)).isEqualTo("false")
    }

    @Test
    fun aRendererKilledTakesOnlyItsOwnPost() = runBlocking {
        val first = Recorder()
        val victim = host(0, recorder = first)
        val neighbour = host(1)
        assertThat(withContext(SpiralPostsMainThread) { victim.terminate() }).isTrue()
        assertThat(withTimeout(10.seconds) { first.gone.await() }).isEqualTo(SpiralGoneReason.Killed)
        assertThat(withContext(SpiralPostsMainThread) { neighbour.ping(2.seconds) }).isTrue()
    }

    @Test
    fun aPostMountsAndPaints() = runBlocking {
        val host = host(0)
        assertThat(host.mount("export default function App() { return <div>hi</div>; }")).isInstanceOf(SpiralPostWebHost.CallResult.Ok::class.java)
        assertThat(host.page("JSON.stringify(window.__spiralShell.status())")).contains("\\\"mounted\\\":true")
    }

    @Test
    fun theDenyHandlerAnswersARealWebView() = runBlocking {
        val host = host(0)
        // Script loads from the shell's page: only a published path loads; a query or an unknown path is the empty 403
        val loads = """
            (() => {
              const load = (src) => new Promise((done) => {
                const s = document.createElement('script');
                s.src = src; s.onload = () => done('loaded'); s.onerror = () => done('refused');
                document.head.appendChild(s);
              });
              const frame = () => new Promise((done) => {
                const f = document.createElement('iframe');
                f.src = '/index.html';
                f.onload = () => {
                  let size; try { size = f.contentDocument.documentElement.outerHTML.length; } catch (e) { size = e.name; }
                  done(String(size));
                };
                document.body.appendChild(f);
              });
              Promise.all([load('/shell.js'), load('/shell.js?x=1'), load('/nothing.js'), frame()])
                .then((r) => { window.__denyResult = r.join(','); });
            })();
        """.trimIndent()
        host.page(loads)
        var result = "null"
        withTimeout(10.seconds) {
            while (result == "null") {
                kotlinx.coroutines.delay(100)
                result = host.page("window.__denyResult || null")
            }
        }
        val parts = result.trim('"').split(",")
        assertThat(parts.take(3)).containsExactly("loaded", "refused", "refused").inOrder()
        // The shell's own document asked for in a frame comes back empty: no shell inside a shell
        assertThat(parts[3].toIntOrNull() ?: 0).isLessThan(100)
    }
}
