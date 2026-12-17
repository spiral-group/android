/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * A callback that stays the same object while it always calls the latest [callback]. The timeline hands these to its rows: a row whose
 * callbacks were remade with each state would recompose on every receipt and typing change (A15 § 10.2, gate G7).
 */
@Composable
internal fun <A> stableCallback(callback: (A) -> Unit): (A) -> Unit {
    val latest by rememberUpdatedState(callback)
    return remember { { a -> latest(a) } }
}

/** [stableCallback] for two arguments. */
@Composable
internal fun <A, B> stableCallback2(callback: (A, B) -> Unit): (A, B) -> Unit {
    val latest by rememberUpdatedState(callback)
    return remember { { a, b -> latest(a, b) } }
}
