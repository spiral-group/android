/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch

/**
 * Scrolls the root of a tab to the top when the tab is tapped again. Each tap is a coroutine of its own: a scroll that the person's
 * finger interrupts ends with a cancellation, which must not end the collection of the next taps.
 */
@Composable
fun HomeTabReselectionEffect(
    scope: HomeTabScope,
    scrollToTop: suspend () -> Unit,
) {
    val latestScrollToTop by rememberUpdatedState(scrollToTop)
    LaunchedEffect(scope) {
        scope.reselections.collect {
            launch { latestScrollToTop() }
        }
    }
}
