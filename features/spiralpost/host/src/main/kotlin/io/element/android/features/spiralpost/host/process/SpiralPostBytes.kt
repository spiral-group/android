/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.libraries.core.extensions.runCatchingExceptions
import java.net.URI

/**
 * The only source of bytes a post's WebView gets (W9 § 8.5): what iOS's scheme handler answers, on private https origins that never
 * resolve. Everything else is refused with an empty 403, never `null` ("load it yourself"), except a `data:` URL that isn't for the
 * main frame (the people's pictures are `data:` URLs; `frame-src 'none'` stops a `data:` document in a frame).
 *
 * One artifact at a time, the slot's own: registered before `mount`, dropped on unmount. Read off the main thread, so it is one
 * immutable snapshot behind a volatile field. Its document and every policy are the SDK's (P5), written in the main process: served
 * here as they came.
 *
 * @param asset the bytes of a file under the shell's assets (`spiral-shell/…`), or null.
 * @param shellPolicy the shell's `Content-Security-Policy`, for [SpiralPostOrigins.SHELL_ORIGIN].
 */
class SpiralPostBytes(private val asset: (String) -> ByteArray?, private val shellPolicy: String) {
    private class Registered(val generation: Long, val host: String, val document: ByteArray, val source: ByteArray, val policy: String)

    @Volatile
    private var registered: Registered? = null

    sealed interface Answer {
        class Serve(val mime: String, val headers: Map<String, String>, val body: ByteArray) : Answer

        data object Refuse : Answer

        /** `null` to the WebView: a `data:` URL for a frame. */
        data object LetThrough : Answer
    }

    /**
     * Makes [source] the slot's artifact, for the mount [generation], with its [document] and [policy] as the SDK wrote them for
     * [SpiralPostOrigins.artifactHost] of [digest]; the URL of its document.
     */
    fun register(generation: Long, digest: String, source: String, document: String, policy: String): String {
        val host = SpiralPostOrigins.artifactHost(digest)
        registered = Registered(generation, host, document.encodeToByteArray(), source.encodeToByteArray(), policy)
        return "https://$host/index.html"
    }

    /** Drops [generation]'s artifact; a newer mount's stays (a late unmount must not take the next post's bytes). */
    fun unregister(generation: Long) {
        if (registered?.generation == generation) registered = null
    }

    fun unregisterAll() {
        registered = null
    }

    fun answer(url: String, method: String, isMainFrame: Boolean): Answer {
        val uri = runCatchingExceptions { URI(url) }.getOrNull() ?: return Answer.Refuse
        if (uri.scheme.equals("data", ignoreCase = true)) return if (isMainFrame) Answer.Refuse else Answer.LetThrough
        val isPlainGet = uri.scheme == "https" && method == "GET" && uri.port == -1
        if (!isPlainGet || uri.rawQuery != null || uri.rawUserInfo != null) return Answer.Refuse
        val host = uri.host ?: return Answer.Refuse
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        if (host == SpiralPostOrigins.SHELL_HOST) {
            return when (path) {
                // A post asking for the shell in its own frame is refused (iOS corpus `spiral-nav-shell`)
                "/", "/index.html" -> if (isMainFrame) serve("shell.html", "text/html", shellPolicy) else Answer.Refuse
                "/shell.js" -> serve("shell.js", "text/javascript", shellPolicy)
                else -> Answer.Refuse
            }
        }
        val artifact = registered?.takeIf { it.host == host } ?: return Answer.Refuse
        // Nothing of a post ever loads as the main frame: its document lives in a frame, the rest are its subresources
        if (isMainFrame) return Answer.Refuse
        val policy = artifact.policy
        return when (path) {
            "/", "/index.html" -> bytes(artifact.document, "text/html", policy)
            "/app.jsx" -> bytes(artifact.source, "text/plain", policy)
            "/runtime/v1/ui.css" -> serve("runtime-v1-ui.css", "text/css", policy)
            in RUNTIME_SCRIPTS -> serve("runtime-v1-" + path.substringAfterLast('/'), "text/javascript", policy)
            else -> Answer.Refuse
        }
    }

    private fun serve(file: String, mime: String, policy: String): Answer = asset("spiral-shell/$file")?.let { bytes(it, mime, policy) } ?: Answer.Refuse

    private fun bytes(body: ByteArray, mime: String, policy: String) = Answer.Serve(
        mime = mime,
        headers = mapOf(
            "Cache-Control" to "no-store",
            "Content-Length" to body.size.toString(),
            "Access-Control-Allow-Origin" to "*",
            "Content-Security-Policy" to policy,
            "Referrer-Policy" to "no-referrer",
            "X-Content-Type-Options" to "nosniff",
            "X-DNS-Prefetch-Control" to "off",
            "Permissions-Policy" to DENIED_FEATURES,
        ),
        body = body,
    )

    companion object {
        private val RUNTIME_SCRIPTS = listOf("bootstrap", "react", "sdk", "ui", "play", "compile").map { "/runtime/v1/$it.js" }

        private const val DENIED_FEATURES =
            "accelerometer=(), ambient-light-sensor=(), autoplay=(), bluetooth=(), browsing-topics=(), camera=(), clipboard-read=(), " +
                "clipboard-write=(), compute-pressure=(), display-capture=(), encrypted-media=(), fullscreen=(), gamepad=(), geolocation=(), " +
                "gyroscope=(), hid=(), identity-credentials-get=(), idle-detection=(), local-fonts=(), magnetometer=(), microphone=(), midi=(), " +
                "otp-credentials=(), payment=(), picture-in-picture=(), publickey-credentials-create=(), publickey-credentials-get=(), " +
                "screen-wake-lock=(), serial=(), speaker-selection=(), storage-access=(), usb=(), web-share=(), window-management=(), " +
                "xr-spatial-tracking=(), attribution-reporting=(), join-ad-interest-group=(), run-ad-auction=(), shared-storage=(), " +
                "private-state-token-issuance=()"
    }
}
