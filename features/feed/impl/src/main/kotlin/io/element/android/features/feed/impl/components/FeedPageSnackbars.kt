/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState

/**
 * A Feed page with the session's snackbars: what a page or a share that ended says shows where the person is, not once they are back
 * on Home. [content] places the host: its scaffold's slot, or over the post page's comment field. Each message is shown by one host.
 */
@Composable
internal fun FeedPageSnackbars(dispatcher: SnackbarDispatcher, content: @Composable (snackbarHost: @Composable () -> Unit) -> Unit) {
    val message by dispatcher.collectSnackbarMessageAsState()
    CompositionLocalProvider(LocalSnackbarDispatcher provides dispatcher) {
        val hostState = rememberSnackbarHostState(snackbarMessage = message)
        content { SnackbarHost(hostState) }
    }
}
