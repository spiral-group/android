/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.play

import io.element.android.libraries.spiralrules.posts.SpiralWebViewPackage

/** What the system says of the phone's WebView, asked without loading WebView into this process. */
interface WebViewPackageSource {
    /** `Build.VERSION.SDK_INT`. */
    val sdk: Int

    /** The current WebView package; its name and version are missing when the phone names none. Throws when it can't be read. */
    fun read(): SpiralWebViewPackage
}
