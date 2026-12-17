/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.features.spiralpost.host.process.SpiralPostGate
import io.element.android.features.spiralpost.host.process.SpiralPostsStartup
import org.junit.Test

/** `:posts`' start: a step that fails ends it, and nothing of WebView runs after a failed filter or gate. */
class SpiralPostsStartupTest {
    private val steps = mutableListOf<String>()
    private var onDone: ((SpiralPostsStartup.WebViewFailure?) -> Unit)? = null

    private var installed = "158"
    private var refusal: SpiralPostGate.Refusal? = null
    private var webViewThrows: Throwable? = null
    private var gateThrows: Throwable? = null
    private var answersThenThrows: Throwable? = null
    private var processesEnded = 0

    private fun startup(filter: String? = null, gate: SpiralPostGate.Refusal? = null) = SpiralPostsStartup(
        dataDirectory = { steps += "data" },
        filter = {
            steps += "filter"
            filter
        },
        gate = {
            steps += "gate"
            gateThrows?.let { thrown -> throw thrown }
            refusal to installed
        },
        prepareWebView = {
            steps += "webview"
            webViewThrows?.let { thrown -> throw thrown }
            onDone = it
            answersThenThrows?.let { thrown ->
                it(null)
                throw thrown
            }
        },
        webViewVersion = { installed },
        endProcess = { processesEnded++ },
    ).also { refusal = gate }

    @Test
    fun `a filter that failed means no gate, no WebView, not live, and why`() {
        val heard = mutableListOf<SpiralPostsReady>()
        startup(filter = "probe: an inet socket opened").start { heard += it }
        assertThat(steps).containsExactly("data", "filter").inOrder()
        assertThat(heard).containsExactly(SpiralPostsReady(isLive = false, why = "probe: an inet socket opened", webViewVersion = "", isWebViewRefused = false))
    }

    @Test
    fun `a gate that failed means no WebView`() {
        val heard = mutableListOf<SpiralPostsReady>()
        startup(gate = SpiralPostGate.Refusal("android 29", isWebView = false)).start { heard += it }
        assertThat(steps).containsExactly("data", "filter", "gate").inOrder()
        assertThat(heard.single()).isEqualTo(SpiralPostsReady(isLive = false, why = "android 29", webViewVersion = "158", isWebViewRefused = false))
    }

    @Test
    fun `a gate that refused the WebView says so, so the card can offer its update`() {
        val heard = mutableListOf<SpiralPostsReady>()
        startup(gate = SpiralPostGate.Refusal("webview lacks MUTE_AUDIO", isWebView = true)).start { heard += it }
        assertThat(heard.single())
            .isEqualTo(SpiralPostsReady(isLive = false, why = "webview lacks MUTE_AUDIO", webViewVersion = "158", isWebViewRefused = true))
    }

    @Test
    fun `live only once the proxy is applied, and every service hears it, once, each`() {
        val sut = startup()
        val first = mutableListOf<SpiralPostsReady>()
        val second = mutableListOf<SpiralPostsReady>()
        sut.start { first += it }
        sut.start { second += it }
        assertThat(first).isEmpty()
        assertThat(steps).containsExactly("data", "filter", "gate", "webview").inOrder()
        onDone!!(null)
        assertThat(first).containsExactly(SpiralPostsReady(isLive = true, why = "", webViewVersion = "158", isWebViewRefused = false))
        assertThat(second).isEqualTo(first)
        // A service made later in the same process hears the same verdict, and nothing runs again
        val third = mutableListOf<SpiralPostsReady>()
        sut.start { third += it }
        assertThat(third).isEqualTo(first)
        assertThat(steps).hasSize(4)
    }

    @Test
    fun `a proxy that couldn't be applied is not live, for now`() {
        val heard = mutableListOf<SpiralPostsReady>()
        startup().start { heard += it }
        onDone!!(SpiralPostsStartup.proxyFailure(IllegalStateException()))
        assertThat(heard.single()).isEqualTo(
            SpiralPostsReady(isLive = false, why = "proxy: IllegalStateException", webViewVersion = "158", isWebViewRefused = false, isTransient = true)
        )
    }

    @Test
    fun `a proxy the WebView refuses as asked is a refusal of the WebView, never tried again for it`() {
        listOf(UnsupportedOperationException(), IllegalArgumentException()).forEach { refusal ->
            steps.clear()
            val heard = mutableListOf<SpiralPostsReady>()
            val sut = startup()
            sut.start { heard += it }
            onDone!!(SpiralPostsStartup.proxyFailure(refusal))
            val why = "proxy: ${refusal.javaClass.simpleName}"
            // The card offers the WebView's update, and no bind retries it on this WebView
            assertThat(heard.single()).isEqualTo(
                SpiralPostsReady(isLive = false, why = why, webViewVersion = "158", isWebViewRefused = true, isTransient = false)
            )
            steps.clear()
            sut.start { heard += it }
            assertThat(steps).isEmpty()
            assertThat(heard.last()).isEqualTo(heard.first())
        }
    }

    @Test
    fun `a WebView provider that fails to load is the WebView's refusal, not a crash, wherever WebView is first touched`() {
        // What androidx.webkit's static holder throws the first time (ExceptionInInitializerError) and on every call after it
        // (NoClassDefFoundError), and what the framework throws when it finds no provider to load (AndroidRuntimeException)
        val loadFailures = listOf(ExceptionInInitializerError(), NoClassDefFoundError(), android.util.AndroidRuntimeException())
        loadFailures.forEach { thrown ->
            listOf("gate", "webview").forEach { step ->
                steps.clear()
                gateThrows = thrown.takeIf { step == "gate" }
                webViewThrows = thrown.takeIf { step == "webview" }
                val heard = mutableListOf<SpiralPostsReady>()
                startup().start { heard += it }
                // The card offers the WebView's update; no bind retries it on this WebView
                assertThat(heard.single()).isEqualTo(
                    SpiralPostsReady(
                        isLive = false,
                        why = "webview: ${thrown.javaClass.simpleName}",
                        webViewVersion = "158",
                        isWebViewRefused = true,
                        isTransient = false,
                    )
                )
                assertThat(steps.last()).isEqualTo(step)
            }
        }
    }

    @Test
    fun `after a provider that failed to load, a new WebView is judged in a new process, never in this one`() {
        listOf("gate", "webview").forEach { step ->
            steps.clear()
            installed = "158"
            processesEnded = 0
            gateThrows = ExceptionInInitializerError().takeIf { step == "gate" }
            webViewThrows = NoClassDefFoundError().takeIf { step == "webview" }
            val heard = mutableListOf<SpiralPostsReady>()
            val sut = startup()
            sut.start { heard += it }
            assertThat(steps.last()).isEqualTo(step)
            steps.clear()
            // Retry or another service on the same WebView: the same answer, and the process goes on
            sut.start { heard += it }
            assertThat(heard).hasSize(2)
            assertThat(processesEnded).isEqualTo(0)
            // Updated: androidx.webkit would answer from the holder that failed, so this process ends and the system makes a new one
            installed = "159"
            gateThrows = null
            webViewThrows = null
            sut.start { heard += it }
            assertThat(processesEnded).isEqualTo(1)
            assertThat(steps).isEmpty()
            assertThat(heard).hasSize(2)
        }
    }

    @Test
    fun `a gate that threw while WebView was being updated is pinned to the version it judged, so the new one is judged again`() {
        val heard = mutableListOf<SpiralPostsReady>()
        // The update lands in the seconds of the gate's failure: the system already names the new version when the failure is recorded
        gateThrows = ExceptionInInitializerError()
        val sut = SpiralPostsStartup(
            dataDirectory = {},
            filter = { null },
            gate = {
                installed = "159"
                throw gateThrows!!
            },
            prepareWebView = {},
            webViewVersion = { installed },
            endProcess = { processesEnded++ },
        )
        sut.start { heard += it }
        assertThat(heard.single().webViewVersion).isEqualTo("158")
        // The next bind sees a WebView newer than the one refused: judged again, in a new process
        sut.start { heard += it }
        assertThat(processesEnded).isEqualTo(1)
        assertThat(heard).hasSize(1)
    }

    @Test
    fun `a provider load failure wrapped in another exception is still the WebView's refusal`() {
        listOf("gate", "webview").forEach { step ->
            val wrapped = RuntimeException(android.util.AndroidRuntimeException())
            gateThrows = wrapped.takeIf { step == "gate" }
            webViewThrows = wrapped.takeIf { step == "webview" }
            val heard = mutableListOf<SpiralPostsReady>()
            startup().start { heard += it }
            assertThat(heard.single()).isEqualTo(
                SpiralPostsReady(isLive = false, why = "webview: RuntimeException", webViewVersion = "158", isWebViewRefused = true, isTransient = false)
            )
        }
    }

    @Test
    fun `any other throw of WebView's first touch is transient, and the next bind tries again in the same process`() {
        val heard = mutableListOf<SpiralPostsReady>()
        webViewThrows = IllegalStateException()
        val sut = startup()
        sut.start { heard += it }
        assertThat(heard.single()).isEqualTo(
            SpiralPostsReady(isLive = false, why = "webview: IllegalStateException", webViewVersion = "158", isWebViewRefused = false, isTransient = true)
        )
        // Retry binds again: the gate and WebView are asked again here, and this time it holds
        webViewThrows = null
        steps.clear()
        sut.start { heard += it }
        assertThat(steps).containsExactly("gate", "webview").inOrder()
        onDone!!(null)
        assertThat(heard.last()).isEqualTo(SpiralPostsReady(isLive = true, why = "", webViewVersion = "158", isWebViewRefused = false))
        assertThat(processesEnded).isEqualTo(0)
    }

    @Test
    fun `a gate that threw something else is transient too`() {
        val heard = mutableListOf<SpiralPostsReady>()
        gateThrows = SecurityException()
        startup().start { heard += it }
        assertThat(heard.single().isTransient).isTrue()
        assertThat(heard.single().isWebViewRefused).isFalse()
        assertThat(steps.last()).isEqualTo("gate")
    }

    @Test
    fun `a throw after the verdict is only logged, with no second verdict`() {
        val heard = mutableListOf<SpiralPostsReady>()
        answersThenThrows = IllegalStateException()
        startup().start { heard += it }
        assertThat(heard).containsExactly(SpiralPostsReady(isLive = true, why = "", webViewVersion = "158", isWebViewRefused = false))
    }

    @Test(expected = OutOfMemoryError::class)
    fun `the virtual machine's own errors are not a verdict`() {
        gateThrows = OutOfMemoryError()
        startup().start { }
    }

    @Test
    fun `a proxy that couldn't be applied is tried again by the next service, from the gate`() {
        val heard = mutableListOf<SpiralPostsReady>()
        val sut = startup()
        sut.start { heard += it }
        onDone!!(SpiralPostsStartup.proxyFailure(IllegalStateException()))
        steps.clear()
        // The main process binds again: the filter is the process's, the gate and the proxy are asked again
        sut.start { heard += it }
        assertThat(steps).containsExactly("gate", "webview").inOrder()
        onDone!!(null)
        assertThat(heard.last()).isEqualTo(SpiralPostsReady(isLive = true, why = "", webViewVersion = "158", isWebViewRefused = false))
    }

    @Test
    fun `refusals for good are not transient`() {
        val filtered = mutableListOf<SpiralPostsReady>()
        startup(filter = "probe: an inet socket opened").start { filtered += it }
        val gated = mutableListOf<SpiralPostsReady>()
        startup(gate = SpiralPostGate.Refusal("android 29", isWebView = false)).start { gated += it }
        assertThat((filtered + gated).map { it.isTransient }).containsExactly(false, false)
    }

    @Test
    fun `a WebView refused before it loaded is judged again once it was updated, from the gate`() {
        val heard = mutableListOf<SpiralPostsReady>()
        installed = "120"
        val sut = startup(gate = SpiralPostGate.Refusal("webview 120 below 125", isWebView = true))
        sut.start { heard += it }
        // The same WebView: the same answer, nothing asked again
        sut.start { heard += it }
        assertThat(steps).containsExactly("data", "filter", "gate").inOrder()
        assertThat(heard.map { it.isWebViewRefused }).containsExactly(true, true)
        // Updated from the store, the process still alive: the gate again, then WebView; the filter is the process's, never again
        installed = "157"
        refusal = null
        steps.clear()
        sut.start { heard += it }
        assertThat(steps).containsExactly("gate", "webview").inOrder()
        onDone!!(null)
        assertThat(heard.last()).isEqualTo(SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false))
    }

    @Test
    fun `an Android too old is not judged again for a WebView update`() {
        val heard = mutableListOf<SpiralPostsReady>()
        val sut = startup(gate = SpiralPostGate.Refusal("android 29", isWebView = false))
        sut.start { heard += it }
        installed = "157"
        sut.start { heard += it }
        assertThat(steps).containsExactly("data", "filter", "gate").inOrder()
        assertThat(heard).hasSize(2)
    }
}
