/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 * Modified 2026 by the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

// AGENT-PLATFORM: moved from the app module so that ElementThemeApp gives every activity this handler (W3 § 13a)
package io.element.android.libraries.designsystem.utils

import android.content.Context
import androidx.compose.ui.platform.UriHandler
import io.element.android.libraries.androidutils.system.openUrlInExternalApp

class SafeUriHandler(private val context: Context) : UriHandler { // AGENT-PLATFORM: any context, not only an activity
    override fun openUri(uri: String) {
        context.openUrlInExternalApp(uri)
    }
}
