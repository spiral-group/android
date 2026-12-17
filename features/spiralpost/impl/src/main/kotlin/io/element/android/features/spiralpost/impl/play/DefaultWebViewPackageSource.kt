/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.play

import android.os.Build
import android.webkit.WebView
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.spiralrules.posts.SpiralWebViewPackage

/**
 * The one file outside `:posts` that names android.webkit's class, for its static `getCurrentWebViewPackage`: the system's update service
 * answers which package it would load, and nothing is loaded (KonsistSpiralPostsHostTest keeps it to that call).
 */
@ContributesBinding(AppScope::class)
class DefaultWebViewPackageSource : WebViewPackageSource {
    override val sdk: Int = Build.VERSION.SDK_INT

    override fun read(): SpiralWebViewPackage {
        // Asked only from Android 14 (SpiralPostPlay.MIN_SDK); the test is lint's, for API 26
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return SpiralWebViewPackage(null, null)
        val info = WebView.getCurrentWebViewPackage()
        return SpiralWebViewPackage(info?.packageName, info?.versionName)
    }
}
