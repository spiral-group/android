/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether this phone may play interactive posts (W9 § 8.2, § 9): one verdict for the whole app, decided from the Android version and
 * the WebView package without loading WebView here, and from `:posts`' own verdict once it has given one. A WebView update kills only
 * the processes that loaded WebView, never this one, so the package is read again whenever the app comes to the foreground.
 */
interface SpiralPostPlayability {
    /** `null` while posts may run here as far as is known; else why every post is its card. Never [SpiralPostFallback.NeedsNewerApp]. */
    val phone: StateFlow<SpiralPostFallback?>
}
