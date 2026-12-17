/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.seen

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/**
 * The timeline's own scrolls: the opening, keeping its row in place, following the end, a jump, a focus. Any other scroll is the
 * person's, whatever moved it: a finger, TalkBack, a keyboard, a mouse wheel.
 */
@Stable
class OwnScrolls {
    private var running by mutableIntStateOf(0)

    /** Started, so that a scroll that began meanwhile counts as ours. */
    private var started by mutableIntStateOf(0)

    internal val isRunning: Boolean get() = running > 0
    internal val startedCount: Int get() = started

    suspend fun <T> run(block: suspend () -> T): T {
        running++
        started++
        try {
            return block()
        } finally {
            running--
        }
    }
}

@Composable
fun rememberOwnScrolls(): OwnScrolls = remember { OwnScrolls() }

/** Calls [onPersonScroll] when a scroll of the list ends that none of [ownScrolls] made. */
@Composable
internal fun ReportPersonScrolls(lazyListState: LazyListState, ownScrolls: OwnScrolls, onPersonScroll: () -> Unit) {
    val latestOnPersonScrolled by rememberUpdatedState(onPersonScroll)
    LaunchedEffect(lazyListState, ownScrolls) {
        var isOurs = false
        var startedBefore = 0
        snapshotFlow { lazyListState.isScrollInProgress }
            .distinctUntilChanged()
            // The first value is where it stands, not a scroll
            .drop(1)
            .collect { isInProgress ->
                if (isInProgress) {
                    isOurs = ownScrolls.isRunning
                    startedBefore = ownScrolls.startedCount
                } else {
                    val isOursAfterAll = isOurs || ownScrolls.isRunning || ownScrolls.startedCount != startedBefore
                    if (!isOursAfterAll) latestOnPersonScrolled()
                }
            }
    }
}
