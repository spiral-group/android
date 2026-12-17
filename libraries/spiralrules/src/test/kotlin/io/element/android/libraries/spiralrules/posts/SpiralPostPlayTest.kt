/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.posts

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback.NeedsNewerApp
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback.NeedsWebViewUpdate
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback.PhoneCannotPlay
import io.element.android.libraries.spiralrules.posts.SpiralPostsVerdict.Live
import io.element.android.libraries.spiralrules.posts.SpiralPostsVerdict.Retrying
import io.element.android.libraries.spiralrules.posts.SpiralPostsVerdict.Unavailable
import io.element.android.libraries.spiralrules.posts.SpiralPostsVerdict.Unknown
import io.element.android.libraries.spiralrules.posts.SpiralPostsVerdict.WebViewRefused
import org.junit.Test

/** W9 § 8.2 and § 9: when a post runs, and what its card says when it can't. */
class SpiralPostPlayTest {
    private val google = "com.google.android.webview"
    private val aosp = "com.android.webview"

    private class Phone(val sdk: Int, val pkg: String?, val version: String?, val posts: SpiralPostsVerdict, val expected: SpiralPostFallback?)

    // sdk, package, version, `:posts`' verdict → the phone's fallback (null: posts may run)
    private val phones = listOf(
        // A phone with everything; the floors themselves
        Phone(37, google, "157.0.8103.50", Unknown, null),
        Phone(37, google, "157.0.8103.50", Live, null),
        Phone(34, google, "145.0.1", Unknown, null),
        // Below Android 14 every post is the card, whatever the WebView or `:posts` (which isn't started there; AD69 (1))
        Phone(33, google, "157.0.8103.50", Unknown, PhoneCannotPlay),
        Phone(33, google, "157.0.8103.50", Live, PhoneCannotPlay),
        Phone(30, google, "157.0.8103.50", Unknown, PhoneCannotPlay),
        Phone(29, google, "157.0.8103.50", Unknown, PhoneCannotPlay),
        Phone(24, null, null, Unknown, PhoneCannotPlay),
        Phone(29, google, "157.0.8103.50", Live, PhoneCannotPlay),
        // A WebView below the floor, none, or one whose version can't be read: its update, from its own package's page
        Phone(37, google, "144.0.7", Unknown, NeedsWebViewUpdate(google)),
        Phone(34, aosp, "120.0.6099.230", Unknown, NeedsWebViewUpdate(aosp)),
        Phone(37, google, "garbage", Unknown, NeedsWebViewUpdate(google)),
        Phone(37, google, null, Unknown, NeedsWebViewUpdate(google)),
        Phone(37, null, null, Unknown, NeedsWebViewUpdate(google)),
        Phone(37, " ", "157.0", Unknown, null),
        Phone(37, " ", "100.0", Unknown, NeedsWebViewUpdate(google)),
        // An old WebView is the main process's to see: `:posts` saying live doesn't override it
        Phone(37, google, "144.0.7", Live, NeedsWebViewUpdate(google)),
        // `:posts` refused the WebView (a missing feature, a renderer in process): the same update
        Phone(37, google, "157.0.8103.50", WebViewRefused, NeedsWebViewUpdate(google)),
        // `:posts` refused this phone for another reason (the filter, its proof, the gate's floor): no update helps
        Phone(37, google, "157.0.8103.50", Unavailable, PhoneCannotPlay),
        // A failure a moment may cure (a bind refused, the proxy not applied) says nothing against the phone: the row says try again
        Phone(37, google, "157.0.8103.50", Retrying, null),
        Phone(29, google, "157.0.8103.50", Retrying, PhoneCannotPlay),
        Phone(37, google, "144.0.7", Retrying, NeedsWebViewUpdate(google)),
    )

    // A read that failed is not "no WebView": the WebView is left to `:posts`, the Android version still decides
    private val unread = listOf(
        Phone(37, null, null, Unknown, null),
        Phone(37, null, null, WebViewRefused, NeedsWebViewUpdate(google)),
        Phone(37, null, null, Unavailable, PhoneCannotPlay),
        Phone(37, null, null, Retrying, null),
        Phone(29, null, null, Unknown, PhoneCannotPlay),
    )

    @Test
    fun `the phone's verdict, each vector`() {
        for (p in phones) {
            assertWithMessage("sdk ${p.sdk}, ${p.pkg}, ${p.version}, ${p.posts}")
                .that(SpiralPostPlay.phone(p.sdk, SpiralWebViewPackage(p.pkg, p.version), p.posts))
                .isEqualTo(p.expected)
        }
        for (p in unread) {
            assertWithMessage("sdk ${p.sdk}, unread, ${p.posts}").that(SpiralPostPlay.phone(p.sdk, null, p.posts)).isEqualTo(p.expected)
        }
    }

    @Test
    fun `a post's card, each vector`() {
        // phone, the SDK's answer for the event's runtime → the card. Which runtimes play is the SDK's (W9 `runtime` vectors)
        val vectors = listOf(
            Triple(null, true, null),
            Triple(null, false, NeedsNewerApp),
            // The phone first: no app update makes this phone play anything
            Triple(PhoneCannotPlay, true, PhoneCannotPlay),
            Triple(PhoneCannotPlay, false, PhoneCannotPlay),
            Triple(NeedsWebViewUpdate(google), true, NeedsWebViewUpdate(google)),
            Triple(NeedsWebViewUpdate(google), false, NeedsWebViewUpdate(google)),
        )
        for ((phone, isRuntimeSupported, expected) in vectors) {
            assertWithMessage("$phone, supported $isRuntimeSupported").that(SpiralPostPlay.card(phone, isRuntimeSupported)).isEqualTo(expected)
        }
    }

    @Test
    fun `the precheck names the first thing that fails`() {
        val vectors = listOf(
            Triple(29, "157.0", SpiralPostPlay.Precheck.OldAndroid),
            Triple(30, "157.0", SpiralPostPlay.Precheck.OldAndroid),
            Triple(33, "157.0", SpiralPostPlay.Precheck.OldAndroid),
            Triple(34, null, SpiralPostPlay.Precheck.NoWebView),
            Triple(34, "x.1", SpiralPostPlay.Precheck.NoWebView),
            Triple(34, "144.9.9", SpiralPostPlay.Precheck.WebViewTooOld(144)),
            Triple(34, "145", null),
        )
        for ((sdk, version, expected) in vectors) {
            assertWithMessage("$sdk, $version").that(SpiralPostPlay.precheck(sdk, version)).isEqualTo(expected)
        }
    }
}
