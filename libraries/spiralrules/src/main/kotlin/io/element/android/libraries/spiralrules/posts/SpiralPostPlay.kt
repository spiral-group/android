/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.posts

/**
 * Why a post shows its card and nothing more (W9 § 8.2, § 9; AD33, AD68, AD69), beyond «it isn't running yet», which needs no reason.
 */
sealed interface SpiralPostFallback {
    /** The post was written for a runtime this build doesn't carry (W9 § 1.1): «Update the app». */
    data object NeedsNewerApp : SpiralPostFallback

    /** Android below [SpiralPostPlay.MIN_SDK] (14), or the posts' process can't run here: no update helps. */
    data object PhoneCannotPlay : SpiralPostFallback

    /** The phone's WebView is too old or lacks what the host needs: its own update helps, from [packageName]'s store page. */
    data class NeedsWebViewUpdate(val packageName: String) : SpiralPostFallback

    /**
     * The post came in the clear into an encrypted room, as Rust answers (rings-and-clear-posts-1.0.5 § B3): «Unencrypted post not
     * opened.», no Retry, no line of its actions. Nothing cures it on this side.
     */
    data object SentInClear : SpiralPostFallback
}

/**
 * What the system said of the current WebView package: its [name] and [version] as given, either missing when the phone names none (a
 * WebView disabled or removed). A read that failed is no [SpiralWebViewPackage] at all: not known, not "none".
 */
data class SpiralWebViewPackage(val name: String?, val version: String?)

/** What the posts' process said of itself (`SpiralPostsReady`), as far as the card cares. */
enum class SpiralPostsVerdict {
    /** Not bound, starting, or restarting: nothing is known beyond what the main process can see. */
    Unknown,
    Live,

    /** The gate refused this WebView. */
    WebViewRefused,

    /** Anything else refused it for good: the seccomp filter or its proof, the gate's floor. */
    Unavailable,

    /**
     * It couldn't start this time for a reason a moment may cure (the service not bound, the dead proxy not applied): nothing is known
     * against the phone, its posts say «try again», and the binding is tried again (W9 § 4.10, I3d).
     */
    Retrying,
}

/**
 * The rule that decides whether posts may run on this phone and what a post's card says when they may not (W9 § 8.2, § 9). Pure: the
 * main process feeds it what it can know without loading WebView (the Android version, the WebView package's name and version), plus
 * `:posts`' verdict once it has one; the `:posts` gate uses the same floors before it checks WebView's features.
 */
object SpiralPostPlay {
    /**
     * Android 14: the floor of live posts, and the one place it is decided (AD69 (1), 2026-12-07, replacing AD68 (2)'s Android 11). A post
     * runs in its own process from 11 (`SurfaceControlViewHost`), but its keyboard and input weren't proved on 11–13; below this floor every
     * post is its card. Every gate of live posts, `@RequiresApi` included, names this constant.
     */
    const val MIN_SDK = 34

    /** I1's floor for the WebView's major version (W9 § 8.2). */
    const val MIN_WEBVIEW_MAJOR = 145

    /** Whose store page the update opens when the phone names no WebView package (one disabled or removed). */
    const val DEFAULT_WEBVIEW_PACKAGE = "com.google.android.webview"

    /** `157.0.8103.50` → 157; none for anything that doesn't start with a number. */
    fun majorOf(version: String?): Int? = version?.substringBefore('.')?.toIntOrNull()

    /** Why the Android version or the WebView's version rules posts out, before any feature is asked; `null` when they don't. */
    fun precheck(sdk: Int, webViewVersion: String?): Precheck? {
        if (sdk < MIN_SDK) return Precheck.OldAndroid
        val major = majorOf(webViewVersion) ?: return Precheck.NoWebView
        if (major < MIN_WEBVIEW_MAJOR) return Precheck.WebViewTooOld(major)
        return null
    }

    sealed interface Precheck {
        data object OldAndroid : Precheck

        data object NoWebView : Precheck

        data class WebViewTooOld(val major: Int) : Precheck
    }

    /**
     * The phone's verdict: `null` when posts may run here as far as is known, else why every post is its card. What the main process
     * sees decides first; `:posts`, which checks more, can only add a refusal.
     *
     * @param sdk `Build.VERSION.SDK_INT`.
     * @param webView the current WebView package as last read; none when it couldn't be read, which leaves the WebView to `:posts`.
     * @param posts what `:posts` said, if anything.
     */
    fun phone(sdk: Int, webView: SpiralWebViewPackage?, posts: SpiralPostsVerdict): SpiralPostFallback? {
        val update = SpiralPostFallback.NeedsWebViewUpdate(webView?.name?.takeIf { it.isNotBlank() } ?: DEFAULT_WEBVIEW_PACKAGE)
        val precheck = if (webView == null) {
            Precheck.OldAndroid.takeIf { sdk < MIN_SDK }
        } else {
            precheck(sdk, webView.version)
        }
        return when (precheck) {
            Precheck.OldAndroid -> SpiralPostFallback.PhoneCannotPlay
            Precheck.NoWebView, is Precheck.WebViewTooOld -> update
            null -> when (posts) {
                SpiralPostsVerdict.Unknown, SpiralPostsVerdict.Live, SpiralPostsVerdict.Retrying -> null
                SpiralPostsVerdict.WebViewRefused -> update
                SpiralPostsVerdict.Unavailable -> SpiralPostFallback.PhoneCannotPlay
            }
        }
    }

    /**
     * One post's card: the phone's verdict first, since no app update makes this phone play anything; then whether its runtime plays
     * here ([isRuntimeSupported], the SDK's answer for the post's `runtime`). `null`: the card is only the cover of a post that may run.
     */
    fun card(phone: SpiralPostFallback?, isRuntimeSupported: Boolean): SpiralPostFallback? =
        phone ?: SpiralPostFallback.NeedsNewerApp.takeIf { !isRuntimeSupported }
}
