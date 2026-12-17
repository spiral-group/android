/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.content.Context
import android.os.Process
import android.util.AndroidRuntimeException
import android.webkit.WebView
import androidx.annotation.RequiresApi
import androidx.webkit.ProfileStore
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import timber.log.Timber
import kotlin.coroutines.cancellation.CancellationException

/**
 * What `:posts` does once per process, in this order, each step only if the last one held (W9 § 8.2–8.5, I1b § 10.1): its own data
 * directory; the seccomp filter and its proof, so the network service WebView starts is born filtered; the gate, whose feature checks
 * are the first to load WebView's provider; then stale profiles deleted and the dead proxy applied. A step that fails ends it: nothing of
 * WebView runs after it, and every service hears why. A throw of the gate or the WebView step is a verdict too ([webViewFailure]), never a
 * crash of `:posts`. The service may be created again in the same process (after its last client unbound); this isn't. Main thread only.
 *
 * @param dataDirectory WebView's data directory for this process.
 * @param filter the filter's install and proof; `null` when it holds.
 * @param gate the gate's refusal (`null` when posts may run) and the WebView's version; it loads WebView's provider.
 * @param prepareWebView stale profiles and the proxy; calls back with `null` once the proxy is applied, else why it isn't.
 * @param webViewVersion the WebView package's version as the system names it, read without loading WebView.
 * @param endProcess ends this process, so that the system makes a new one for the bound service.
 */
class SpiralPostsStartup(
    private val dataDirectory: () -> Unit,
    private val filter: () -> String?,
    private val gate: () -> Pair<SpiralPostGate.Refusal?, String>,
    private val prepareWebView: (onDone: (WebViewFailure?) -> Unit) -> Unit,
    private val webViewVersion: () -> String?,
    private val endProcess: () -> Unit,
) {
    private var started = false

    // WebView's provider failed to load in this process: androidx.webkit keeps that failure in a static holder for the process's life
    private var isProviderBroken = false
    private var report: SpiralPostsReady? = null
    private val waiting = mutableListOf<(SpiralPostsReady) -> Unit>()

    /**
     * [onReady] hears the verdict once: at once if it is known, else when the last step ends. A refusal of the WebView is known only for
     * the version it judged: WebView's update kills the processes that loaded it, and a refusal made before that left this one alive, so
     * a new version is judged again, from the gate (the data directory and the filter are the process's, set once). So is a transient
     * failure (the proxy not applied): the main process binds again to try once more (I3d), and must not hear the old answer. A WebView
     * whose provider failed to load here can't be judged again here: this process ends instead, and the system makes a new one for the
     * service still bound, which judges the new WebView from the start.
     */
    fun start(onReady: (SpiralPostsReady) -> Unit) {
        report?.let { known ->
            val isStale = known.isTransient || known.isWebViewRefused && webViewVersion().orEmpty() != known.webViewVersion
            if (!isStale) return onReady(known)
            if (isProviderBroken) return endProcess()
            report = null
            waiting += onReady
            return judge()
        }
        waiting += onReady
        if (started) return
        started = true
        dataDirectory()
        filter()?.let { return settle(SpiralPostsReady(isLive = false, why = it, webViewVersion = "", isWebViewRefused = false)) }
        judge()
    }

    private fun judge() {
        // Read before the gate: a gate that throws because WebView is being updated would otherwise be recorded at the new version, which
        // then never looks stale, and «update your WebView» would stay on an up-to-date WebView for this process's life
        val judged = versionOrEmpty()
        val (refusal, version) = touchingWebView { gate() }.getOrElse { return settleFailure(webViewFailure(it), judged) }
        if (refusal != null) return settle(SpiralPostsReady(isLive = false, why = refusal.why, webViewVersion = version, isWebViewRefused = refusal.isWebView))
        // A proxy that couldn't be applied this time may be applied the next: transient, unlike the filter and the gate. One the WebView
        // refused as asked is the WebView's refusal, as the gate's are: judged again for its next version
        var isAnswered = false
        val onDone = { failure: WebViewFailure? ->
            isAnswered = true
            val isRefused = failure?.isWebViewRefused == true
            settle(
                SpiralPostsReady(
                    isLive = failure == null,
                    why = failure?.why.orEmpty(),
                    webViewVersion = version,
                    isWebViewRefused = isRefused,
                    isTransient = failure != null && !isRefused,
                )
            )
        }
        touchingWebView { prepareWebView(onDone) }
            .onFailure { if (!isAnswered) onDone(webViewFailure(it)) else Timber.w("WebView threw after the verdict: ${it.javaClass.simpleName}") }
    }

    private fun settleFailure(failure: WebViewFailure, version: String) = settle(
        SpiralPostsReady(
            isLive = false,
            why = failure.why,
            webViewVersion = version,
            isWebViewRefused = failure.isWebViewRefused,
            isTransient = !failure.isWebViewRefused,
        )
    )

    private fun versionOrEmpty() = touchingWebView { webViewVersion() }.getOrNull().orEmpty()

    private fun webViewFailure(thrown: Throwable) = webViewFailureOf(thrown).also { if (isProviderLoadFailure(thrown)) isProviderBroken = true }

    /** A service destroyed before the verdict doesn't hear it. */
    fun forget(onReady: (SpiralPostsReady) -> Unit) {
        waiting -= onReady
    }

    private fun settle(ready: SpiralPostsReady) {
        report = ready
        waiting.toList().also { waiting.clear() }.forEach { it(ready) }
    }

    /**
     * Why WebView isn't ready: a step that touches it threw, or the proxy isn't applied ([why], for the log); [isWebViewRefused]: the
     * WebView can't do it here, which no bind changes.
     */
    data class WebViewFailure(val why: String, val isWebViewRefused: Boolean)

    companion object {
        /**
         * What a throw of `setProxyOverride` says. The gate saw `PROXY_OVERRIDE` supported and our rule is a constant, so the WebView
         * refusing the feature or the rule (`UnsupportedOperationException`, `IllegalArgumentException`) will refuse it on every bind:
         * this phone can't play posts until the WebView changes. Anything else (WebView failing to load mid-update, say) may pass.
         */
        fun proxyFailure(thrown: Throwable) = WebViewFailure(
            why = "proxy: ${thrown.javaClass.simpleName}",
            isWebViewRefused = thrown is UnsupportedOperationException || thrown is IllegalArgumentException,
        )

        /**
         * What a throw of the gate or the WebView step says. WebView's provider failing to load ([isProviderLoadFailure]) is the WebView's
         * refusal, as the gate's are: the card offers its update, nothing rebinds, and its next version is judged in a new process. Any
         * other exception may pass: transient, so the main process binds again (Retry too).
         */
        fun webViewFailureOf(thrown: Throwable) =
            WebViewFailure(why = "webview: ${thrown.javaClass.simpleName}", isWebViewRefused = isProviderLoadFailure(thrown))

        /**
         * WebView's provider didn't load, here or in its cause: a [LinkageError] (androidx.webkit loads the provider in a static holder at
         * its first feature check, so a failure there is `ExceptionInInitializerError`, and `NoClassDefFoundError` at every call after
         * it; `UnsatisfiedLinkError` for its native library), or the framework's [AndroidRuntimeException] for a WebView missing, disabled
         * or broken («Failed to load WebView provider»).
         */
        fun isProviderLoadFailure(thrown: Throwable) =
            generateSequence(thrown) { it.cause }.take(MAX_CAUSES).any { it is LinkageError || it is AndroidRuntimeException }

        private const val MAX_CAUSES = 8

        /**
         * Runs a step that touches WebView, catching what WebView's loading may throw: any [Exception] ([CancellationException] is
         * rethrown) and any [LinkageError], which is how a provider that fails to load surfaces. Every other [Error] stays a crash: the
         * virtual machine's own ([OutOfMemoryError], [StackOverflowError]) leave nothing to answer with.
         */
        inline fun <T> touchingWebView(block: () -> T): Result<T> = try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } catch (e: LinkageError) {
            Result.failure(e)
        }
    }
}

/** The one [SpiralPostsStartup] of the `:posts` process, with the real steps. */
@RequiresApi(SpiralPostPlay.MIN_SDK)
object SpiralPostsProcess {
    private const val DATA_DIRECTORY_SUFFIX = "posts"
    private const val DEAD_PROXY = "http://127.0.0.1:1"

    private var startup: SpiralPostsStartup? = null

    fun start(context: Context, onReady: (SpiralPostsReady) -> Unit) {
        val current = startup ?: SpiralPostsStartup(
            dataDirectory = { WebView.setDataDirectorySuffix(DATA_DIRECTORY_SUFFIX) },
            filter = SpiralPostsFilter::install,
            gate = { SpiralPostGate.check(context) },
            prepareWebView = ::prepareWebView,
            webViewVersion = { SpiralPostGate.webViewVersion(context) },
            // Posted, so the service's onCreate returns first
            endProcess = {
                Timber.i("WebView's provider failed to load in this :posts: a new process judges the new WebView")
                SpiralPostsMainThread.handler.post { Process.killProcess(Process.myPid()) }
            },
        ).also { startup = it }
        current.start(onReady)
    }

    fun forget(onReady: (SpiralPostsReady) -> Unit) {
        startup?.forget(onReady)
    }

    private fun prepareWebView(onDone: (SpiralPostsStartup.WebViewFailure?) -> Unit) {
        val store = ProfileStore.getInstance()
        // None is in use yet in this process; a later process's names never repeat them (they carry its pid)
        store.allProfileNames.filter { it.startsWith(SpiralPostsService.PROFILE_PREFIX) }.forEach { name ->
            runCatchingExceptions { store.deleteProfile(name) }.onFailure { Timber.w("A stale posts profile couldn't be deleted") }
        }
        // No bypass, no direct fallback, and loopback goes through it too: the dead proxy holds whatever a page finds past the filter
        val proxy = ProxyConfig.Builder().addProxyRule(DEAD_PROXY).removeImplicitRules().build()
        runCatchingExceptions {
            ProxyController.getInstance().setProxyOverride(proxy, { SpiralPostsMainThread.handler.post(it) }) { onDone(null) }
        }.onFailure { onDone(SpiralPostsStartup.proxyFailure(it)) }
    }
}
