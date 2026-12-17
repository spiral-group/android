/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.test

import io.element.android.features.spiralpost.api.SpiralAppPrivateStore
import io.element.android.libraries.matrix.api.core.EventId

/** A [SpiralAppPrivateStore] in memory; [failure], when set, fails every call. */
class FakeSpiralAppPrivateStore : SpiralAppPrivateStore {
    val states = mutableMapOf<EventId, String>()
    var failure: Throwable? = null
    var reads = 0
        private set
    var writes = 0
        private set

    override suspend fun read(postEventId: EventId): Result<String> {
        reads++
        return failure?.let { Result.failure(it) } ?: Result.success(states[postEventId] ?: "{}")
    }

    override suspend fun replace(postEventId: EventId, stateJson: String): Result<Unit> {
        failure?.let { return Result.failure(it) }
        writes++
        states[postEventId] = stateJson
        return Result.success(Unit)
    }
}
