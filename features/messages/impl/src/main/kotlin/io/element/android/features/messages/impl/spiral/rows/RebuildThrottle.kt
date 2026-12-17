/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import kotlin.time.Duration

/**
 * The first value at once, then at most one per [window], always the newest and never dropping the last (W3 § 2.2): a burst of SDK
 * updates lands together, a lone one isn't delayed.
 */
internal fun <T> Flow<T>.throttleLatest(window: Duration): Flow<T> = conflate().transform { value ->
    emit(value)
    delay(window)
}
