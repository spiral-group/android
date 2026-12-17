/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.content.Context
import android.os.Build
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay

/**
 * The gate (W9 § 8.2, I1 § 9, AD33): live posts or the card, decided once per `:posts` process. Android 14 (AD69),
 * a WebView of at least [SpiralPostPlay.MIN_WEBVIEW_MAJOR] that runs its renderers out of process and has every feature the host relies
 * on. The floors are [SpiralPostPlay]'s, which the main process's card reads too.
 */
object SpiralPostGate {
    /**
     * Why posts may not run.
     *
     * @property why the first thing that failed, for the log.
     * @property isWebView whether the WebView's own update could help (W9 § 9: the card offers it); not for the Android version.
     */
    data class Refusal(val why: String, val isWebView: Boolean)

    val requiredFeatures = listOf(
        WebViewFeature.MULTI_PROCESS,
        WebViewFeature.MULTI_PROFILE,
        WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD,
        WebViewFeature.WEB_MESSAGE_LISTENER,
        WebViewFeature.DOCUMENT_START_SCRIPT,
        WebViewFeature.PROXY_OVERRIDE,
        WebViewFeature.GET_WEB_VIEW_RENDERER,
        WebViewFeature.WEB_VIEW_RENDERER_TERMINATE,
        WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE,
        WebViewFeature.SERVICE_WORKER_BASIC_USAGE,
        WebViewFeature.SERVICE_WORKER_BLOCK_NETWORK_LOADS,
        WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST,
        WebViewFeature.SAFE_BROWSING_ENABLE,
        WebViewFeature.MUTE_AUDIO,
        WebViewFeature.VISUAL_STATE_CALLBACK,
    )

    /** `null` when posts may run; else the first reason they may not. */
    fun decide(sdk: Int, webViewVersion: String?, supports: (String) -> Boolean, isMultiProcess: () -> Boolean): Refusal? {
        when (val precheck = SpiralPostPlay.precheck(sdk, webViewVersion)) {
            SpiralPostPlay.Precheck.OldAndroid -> return Refusal("android $sdk", isWebView = false)
            SpiralPostPlay.Precheck.NoWebView -> return Refusal("no WebView", isWebView = true)
            is SpiralPostPlay.Precheck.WebViewTooOld -> return Refusal("webview ${precheck.major} below ${SpiralPostPlay.MIN_WEBVIEW_MAJOR}", isWebView = true)
            null -> Unit
        }
        requiredFeatures.firstOrNull { !supports(it) }?.let { return Refusal("webview lacks $it", isWebView = true) }
        if (!isMultiProcess()) return Refusal("webview runs its renderer in this process", isWebView = true)
        return null
    }

    /** The WebView package's version as the system's update service names it: nothing of WebView is loaded for it. */
    fun webViewVersion(context: Context): String? = WebViewCompat.getCurrentWebViewPackage(context)?.versionName

    fun check(context: Context): Pair<Refusal?, String> {
        val version = webViewVersion(context)
        val why = decide(Build.VERSION.SDK_INT, version, WebViewFeature::isFeatureSupported) { WebViewCompat.isMultiProcessEnabled() }
        return why to version.orEmpty()
    }
}
