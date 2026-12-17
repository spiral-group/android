/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the store holds now, from the first frame: a page opened over a post the store has draws it at once, never a placeholder first
 * (W12 § 10.4, no jumps). The store's flows are state flows; any other starts from [initial].
 */
@Composable
internal fun <T> rememberStoreState(key: Any?, initial: T, flow: () -> Flow<T>): State<T> {
    val source = remember(key) { flow() }
    @Suppress("UNCHECKED_CAST")
    val now = remember(source) { (source as? StateFlow<T>)?.value ?: initial }
    return source.collectAsState(initial = now)
}
