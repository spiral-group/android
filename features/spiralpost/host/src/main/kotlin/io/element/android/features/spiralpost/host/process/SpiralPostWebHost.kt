/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewMediaIntegrityApiStatusConfig
import androidx.webkit.WebViewRenderProcess
import androidx.webkit.WebViewRenderProcessClient
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.ByteArrayInputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * One post's WebView in `:posts`, with the shell in it (W9 § 8.3–8.6, § 8.10). Made, driven and destroyed on `:posts`' main thread only.
 *
 * - Its Profile is the slot's, set before anything else touches the WebView; its settings and clients are § 8.4's.
 * - Bytes come only from [bytes] (§ 8.5). The page-world guards run in every frame at document start; the relay runs in the isolated
 *   world `spiral-app-host`, where `spiralHost` lives, for the shell's origin only (§ 8.6).
 * - Every message from the relay is checked here (main frame, the shell's origin, its shape, its size) before it goes anywhere.
 * - The shell is driven by `{t:"call"}` messages and answers `{t:"result"}`; nothing is ever interpolated into script.
 *
 * @param context the slot's display context, themed light or dark: the shell's `prefers-color-scheme` follows it.
 * @property profileName the Profile it is made in, its own.
 * @param assets the shell's files.
 * @param shellPolicy the shell's policy, the SDK's.
 * @param listener hears the post's requests and the renderer's end.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
@SuppressLint("SetJavaScriptEnabled")
class SpiralPostWebHost(
    context: Context,
    val profileName: String,
    private val assets: SpiralPostAssets,
    shellPolicy: String,
    private val listener: Listener,
) {
    interface Listener {
        /** A request from the post, through the shell: never the frame's word on activation. */
        fun onRequest(host: SpiralPostWebHost, id: String, method: String, args: String)

        /** The renderer went away; this host is dead and must be replaced. */
        fun onGone(host: SpiralPostWebHost, reason: SpiralGoneReason)

        /**
         * A screen reader acts on one of the page's nodes ([android.view.accessibility.AccessibilityNodeInfo]'s `ACTION_*`), before it is
         * done; [field] is where the field it lands on shows in the view, when it is a double-tap or text into one; [isOnReaderFocus] when it
         * is a scroll of the node the reader's focus is on.
         */
        fun onReaderAction(host: SpiralPostWebHost, action: Int, field: Rect?, isOnReaderFocus: Boolean)

        /** The page refused a screen reader's move [onReaderAction] told of: it moved the reader nowhere. */
        fun onReaderMoveRefused(host: SpiralPostWebHost)

        /** A screen reader's swipe landed where the list doesn't show the post: [place], in the view's pixels, is to be brought into sight. */
        fun onReaderSight(host: SpiralPostWebHost, place: Rect)
    }

    sealed interface CallResult {
        data class Ok(val value: String) : CallResult

        data class Failed(val error: String) : CallResult
    }

    val view: WebView = SpiralPostWebView(context).also {
        it.onReaderAction = { action, field, isOnReaderFocus -> listener.onReaderAction(this, action, field, isOnReaderFocus) }
        it.onReaderMoveRefused = { listener.onReaderMoveRefused(this) }
        it.onReaderSight = { place -> listener.onReaderSight(this, place) }
    }
    val bytes = SpiralPostBytes(assets::read, shellPolicy)

    /** A post's console text reaches the log in a debuggable build only (`SpiralPostConsoleLog`). */
    private val keepsPostText = SpiralPostConsoleLog.keepsPostText(context.applicationInfo)

    var isAlive = true
        private set

    private var replyProxy: JavaScriptReplyProxy? = null
    private var hello = CompletableDeferred<Unit>()
    private val calls = HashMap<String, CompletableDeferred<CallResult>>()
    private var nextCall = 0L

    init {
        // First, before any other call on this WebView (setProfile throws after navigation or script)
        WebViewCompat.setProfile(view, profileName)
        WebViewCompat.getProfile(view).cookieManager.setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        // The kit draws no background either: the slot's root paints the row's ground under both (`SpiralPostOpen.ground`)
        view.setBackgroundColor(Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = View.OVER_SCROLL_NEVER
        configure(view.settings)
        installScripts()
        WebViewCompat.setWebViewRenderProcessClient(view, RendererClient())
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        view.setDownloadListener { _, _, _, _, _ -> Timber.d("A post asked for a download: ignored") }
        view.loadUrl(SpiralPostOrigins.SHELL_URL)
    }

    private fun configure(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.domStorageEnabled = false
        @Suppress("DEPRECATION")
        settings.databaseEnabled = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setGeolocationEnabled(false)
        @Suppress("DEPRECATION")
        settings.saveFormData = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.mediaPlaybackRequiresUserGesture = true
        // With multiple windows refused in onCreateWindow; with false, a `_blank` would load in place of the shell
        settings.setSupportMultipleWindows(true)
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        // The kit scales its own text from `textScale`; WebView must not scale it a second time (W9 § 8.8)
        settings.textZoom = 100
        WebSettingsCompat.setSafeBrowsingEnabled(settings, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) WebSettingsCompat.setPaymentRequestEnabled(settings, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            WebSettingsCompat.setWebAuthenticationSupport(settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ATTRIBUTION_REGISTRATION_BEHAVIOR)) {
            WebSettingsCompat.setAttributionRegistrationBehavior(settings, WebSettingsCompat.ATTRIBUTION_BEHAVIOR_DISABLED)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEBVIEW_MEDIA_INTEGRITY_API_STATUS)) {
            WebSettingsCompat.setWebViewMediaIntegrityApiStatus(
                settings,
                WebViewMediaIntegrityApiStatusConfig.Builder(WebViewMediaIntegrityApiStatusConfig.WEBVIEW_MEDIA_INTEGRITY_API_DISABLED).build(),
            )
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SPECULATIVE_LOADING)) disableSpeculativeLoading(settings)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) WebSettingsCompat.setBackForwardCacheEnabled(settings, false)
    }

    @androidx.annotation.OptIn(markerClass = [WebSettingsCompat.ExperimentalSpeculativeLoading::class])
    private fun disableSpeculativeLoading(settings: WebSettings) =
        WebSettingsCompat.setSpeculativeLoadingStatus(settings, WebSettingsCompat.SPECULATIVE_LOADING_DISABLED)

    @Suppress("OPT_IN_USAGE")
    private fun installScripts() {
        for (guard in EVERY_FRAME_GUARDS) WebViewCompat.addDocumentStartJavaScript(view, assets.text("spiral-shell/host/guards/$guard"), setOf("*"))
        WebViewCompat.addDocumentStartJavaScript(view, assets.text("spiral-shell/host/guards/$SHELL_ONLY_GUARD"), setOf(SpiralPostOrigins.SHELL_ORIGIN))
        val world = WebViewCompat.getExecutionWorld(view, WORLD)
        val origins = setOf(SpiralPostOrigins.SHELL_ORIGIN)
        WebViewCompat.addWebMessageListener(view, HOST_OBJECT, origins, world) { _, message, origin, isMainFrame, proxy ->
            receive(message, origin, isMainFrame, proxy)
        }
        WebViewCompat.addJavaScriptOnEvent(view, assets.text("spiral-shell/host/relay.js"), WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world)
    }

    /** The relay's messages (`relay.js`). Anything not from the shell's main frame, or not of its shape and size, is dropped. */
    private fun receive(message: WebMessageCompat, origin: Uri, isMainFrame: Boolean, proxy: JavaScriptReplyProxy) {
        if (!isMainFrame || origin.toString() != SpiralPostOrigins.SHELL_ORIGIN) {
            Timber.w("A message for the posts host came from another frame or origin: dropped")
            return
        }
        val data = message.data ?: return
        if (SpiralPostWire.utf8Length(data, MAX_MESSAGE_BYTES) == null) {
            Timber.w("An oversized message from the shell: dropped")
            return
        }
        val json = runCatchingExceptions { Json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return
        when (json.string("t")) {
            "hello" -> {
                replyProxy = proxy
                hello.complete(Unit)
            }
            "req" -> {
                val id = json.string("id")?.takeIf(SpiralPostWire::isRequestId) ?: return
                val body = json["body"] as? JsonObject ?: return
                val method = body.string("method") ?: return
                val args = body.string("args") ?: return
                if (SpiralPostWire.utf8Length(args, SpiralPostWire.MAX_ARGS_BYTES) == null) {
                    reply(id, failure("rejected", "request too large"))
                    return
                }
                listener.onRequest(this, id, method, args)
            }
            "result" -> {
                val id = json.string("id") ?: return
                val call = calls.remove(id) ?: return
                val ok = (json["ok"] as? JsonPrimitive)?.booleanOrNull ?: return
                if (ok) {
                    val value = json.string("value")?.takeIf { SpiralPostWire.utf8Length(it, SpiralPostWire.MAX_RESULT_BYTES) != null }
                    call.complete(if (value != null) CallResult.Ok(value) else CallResult.Failed("result too large"))
                } else {
                    call.complete(CallResult.Failed(SpiralPostWire.cut(json.string("error") ?: "failed")))
                }
            }
            "log" -> {
                val body = json["body"] as? JsonObject ?: return
                // A post's console may hold what people wrote: its words only in a debuggable build (`:posts` plants no tree in release)
                Timber.d(SpiralPostConsoleLog.shellLine(body.string("level") ?: "log", body.string("text") ?: "", keepsPostText))
            }
        }
    }

    /** Answers the post's request [id] with the bridge reply [payload] (`{"ok":…}` JSON). */
    fun reply(id: String, payload: String) {
        val proxy = replyProxy ?: return
        val message = buildJsonObject {
            put("t", "reply")
            put("id", id)
            put("payload", payload)
        }
        runCatchingExceptions { proxy.postMessage(message.toString()) }
    }

    /** Whether the shell is up: the relay said hello, and `status` answers (its host channel is installed before it's ready). */
    suspend fun awaitShell(deadline: Duration): Boolean = withTimeoutOrNull(deadline) {
        hello.await()
        while (call("status", "{}", STATUS_DEADLINE) !is CallResult.Ok) {
            if (!isAlive) return@withTimeoutOrNull false
            delay(STATUS_RETRY)
        }
        true
    } ?: false

    /** Runs `__spiralShell[method](args)` through the host channel; null when it doesn't answer within [deadline]. */
    suspend fun call(method: String, argsJson: String, deadline: Duration): CallResult? {
        val proxy = replyProxy ?: return null
        val id = "c${nextCall++}"
        val answer = CompletableDeferred<CallResult>()
        calls[id] = answer
        val message = buildJsonObject {
            put("t", "call")
            put("id", id)
            put("method", method)
            put("args", argsJson)
        }
        return try {
            if (runCatchingExceptions { proxy.postMessage(message.toString()) }.isFailure) return null
            withTimeoutOrNull(deadline) { answer.await() }
        } finally {
            // Answered, timed out or cancelled: never left behind
            calls.remove(id)
        }
    }

    /** Whether the relay said hello: until then there is no shell to drive. */
    val isShellUp: Boolean get() = replyProxy != null

    /** Whether the renderer's main thread still runs anything: the one use of `evaluateJavascript`. */
    suspend fun ping(deadline: Duration): Boolean {
        if (!isAlive) return false
        val answer = CompletableDeferred<Unit>()
        view.evaluateJavascript("1") { answer.complete(Unit) }
        return withTimeoutOrNull(deadline) { answer.await() } != null
    }

    fun terminate(): Boolean = runCatchingExceptions { WebViewCompat.getWebViewRenderProcess(view)?.terminate() ?: false }.getOrDefault(false)

    /** Gone for good (W9 § 8.10). The caller has taken it out of its window. */
    fun destroy() {
        isAlive = false
        calls.values.forEach { it.cancel() }
        calls.clear()
        replyProxy = null
        bytes.unregisterAll()
        runCatchingExceptions { WebViewCompat.removeWebMessageListener(view, HOST_OBJECT) }
        view.stopLoading()
        view.webViewClient = WebViewClient()
        view.webChromeClient = null
        view.destroy()
    }

    private fun failure(code: String, message: String) = buildJsonObject {
        put("ok", false)
        put("code", code)
        put("message", message)
    }.toString()

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            response(bytes.answer(request.url.toString(), request.method, request.isForMainFrame))

        // Nothing navigates: not the shell, not a post, not by a tap
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (isAlive) {
                isAlive = false
                listener.onGone(this@SpiralPostWebHost, if (detail.didCrash()) SpiralGoneReason.Crashed else SpiralGoneReason.Killed)
            }
            // This WebView only; never the app
            return true
        }

        override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) = handler.cancel()

        override fun onReceivedHttpAuthRequest(view: WebView, handler: android.webkit.HttpAuthHandler, host: String?, realm: String?) = handler.cancel()

        override fun onReceivedClientCertRequest(view: WebView, request: android.webkit.ClientCertRequest) = request.cancel()
    }

    private inner class Chrome : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) = false

        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) = callback.invoke(origin, false, false)

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            callback.onReceiveValue(null)
            return true
        }

        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult) = true.also { result.cancel() }

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult) = true.also { result.cancel() }

        override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult) = true.also { result.cancel() }

        // Nothing navigates anyway; the page stays
        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult) = true.also { result.cancel() }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) = callback.onCustomViewHidden()

        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            Timber.d(SpiralPostConsoleLog.pageLine(message.message() ?: "", keepsPostText))
            return true
        }
    }

    private inner class RendererClient : WebViewRenderProcessClient() {
        // A hint only: a post with a long frame is not hung. The watchdog's ping decides
        override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) = Timber.d("A post's renderer is unresponsive")

        override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) = Unit
    }

    companion object {
        const val WORLD = "spiral-app-host"
        const val HOST_OBJECT = "spiralHost"
        private val EVERY_FRAME_GUARDS = listOf("link-guard.js", "webrtc-removal.js", "clipboard-removal.js")
        private const val SHELL_ONLY_GUARD = "console-forward.js"
        private const val MAX_MESSAGE_BYTES = SpiralPostWire.MAX_ARGS_BYTES + 1024
        private val STATUS_DEADLINE = 1.seconds
        private val STATUS_RETRY = 100.milliseconds

        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** A [SpiralPostBytes.Answer] as the WebView takes it; never null but for a frame's `data:` URL. */
        fun response(answer: SpiralPostBytes.Answer): WebResourceResponse? = when (answer) {
            is SpiralPostBytes.Answer.Serve -> WebResourceResponse(answer.mime, "utf-8", 200, "OK", answer.headers, ByteArrayInputStream(answer.body))
            SpiralPostBytes.Answer.Refuse -> WebResourceResponse(
                "text/plain",
                "utf-8",
                403,
                "Forbidden",
                mapOf("Cache-Control" to "no-store", "Content-Length" to "0"),
                ByteArrayInputStream(ByteArray(0)),
            )
            SpiralPostBytes.Answer.LetThrough -> null
        }

        /** Every profile's service workers answer nothing and fetch nothing (W9 § 8.4). */
        fun denyServiceWorkers(profile: androidx.webkit.Profile) {
            val controller = profile.serviceWorkerController
            controller.serviceWorkerWebSettings.blockNetworkLoads = true
            controller.serviceWorkerWebSettings.allowContentAccess = false
            controller.serviceWorkerWebSettings.allowFileAccess = false
            controller.setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = response(SpiralPostBytes.Answer.Refuse)
            })
        }
    }
}

/** The shell's files in the APK's assets, read once per process. */
class SpiralPostAssets(private val context: Context) {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    fun read(path: String): ByteArray? = cache[path]
        ?: runCatchingExceptions { context.assets.open(path).use { it.readBytes() } }.getOrNull()?.also { cache[path] = it }

    fun text(path: String): String = checkNotNull(read(path)) { "missing asset $path" }.decodeToString()
}
