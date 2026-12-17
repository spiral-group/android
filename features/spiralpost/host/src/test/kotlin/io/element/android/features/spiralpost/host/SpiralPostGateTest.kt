/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.process.SpiralPostGate
import org.junit.Test

class SpiralPostGateTest {
    private fun decide(sdk: Int = 37, version: String? = "157.0.8103.50", missing: String? = null, multiProcess: Boolean = true) =
        SpiralPostGate.decide(sdk, version, { it != missing }) { multiProcess }

    private fun webView(why: String) = SpiralPostGate.Refusal(why, isWebView = true)

    @Test
    fun `a phone with everything plays posts`() {
        assertThat(decide()).isNull()
        assertThat(decide(sdk = 34, version = "145.0.1")).isNull()
    }

    @Test
    fun `below Android 14 every post is the card`() {
        assertThat(decide(sdk = 29)).isEqualTo(SpiralPostGate.Refusal("android 29", isWebView = false))
        assertThat(decide(sdk = 30)).isEqualTo(SpiralPostGate.Refusal("android 30", isWebView = false))
        assertThat(decide(sdk = 33)).isEqualTo(SpiralPostGate.Refusal("android 33", isWebView = false))
    }

    @Test
    fun `a WebView below the floor, or none, is the card`() {
        assertThat(decide(version = "144.0.7")).isEqualTo(webView("webview 144 below 145"))
        assertThat(decide(version = null)).isEqualTo(webView("no WebView"))
        assertThat(decide(version = "garbage")).isEqualTo(webView("no WebView"))
    }

    @Test
    fun `any missing feature is the card, each one`() {
        for (feature in SpiralPostGate.requiredFeatures) assertThat(decide(missing = feature)).isEqualTo(webView("webview lacks $feature"))
    }

    @Test
    fun `a renderer in the app's own process is the card`() {
        assertThat(decide(multiProcess = false)).isEqualTo(webView("webview runs its renderer in this process"))
    }
}
