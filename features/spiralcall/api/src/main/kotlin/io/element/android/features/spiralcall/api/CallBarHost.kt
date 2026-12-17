/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.api

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The call bar (W7 § 9, K1–K3 § 6.7): while a call is on and its screen isn't in front, a bar above the logged-in screens
 * leads back to it. Drawn where upstream's native call host was.
 */
interface CallBarHost {
    @Composable
    fun Render(modifier: Modifier, content: @Composable () -> Unit)
}
