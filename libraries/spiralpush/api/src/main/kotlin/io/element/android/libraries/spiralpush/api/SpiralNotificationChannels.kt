/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

/**
 * Every notification channel of the app, upstream's and Spiral's, created once per process off the main thread: at the app's
 * start, and before a push is shown (a push may start the process without the activity).
 */
fun interface SpiralNotificationChannels {
    /**
     * Returns when the channels exist; a second call waits for the first and does nothing more. Never throws: a failure is
     * logged, and the next call tries again.
     */
    suspend fun create()
}
