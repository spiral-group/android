/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.profile

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.profile.SpiralProfileFieldsService
import io.element.android.libraries.matrix.impl.exception.mapClientException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client

class RustSpiralProfileFieldsService(
    private val client: Client,
    private val dispatcher: CoroutineDispatcher,
) : SpiralProfileFieldsService {
    override suspend fun canSet(field: String): Result<Boolean> = call { client.canSetProfileField(field) }

    override suspend fun get(field: String): Result<String?> = call { client.ownProfileField(field) }

    override suspend fun set(field: String, value: String): Result<Unit> = call { client.setOwnProfileField(field, value) }

    override suspend fun delete(field: String): Result<Unit> = call { client.deleteOwnProfileField(field) }

    private suspend fun <T> call(block: suspend () -> T): Result<T> = withContext(dispatcher) {
        runCatchingExceptions { block() }.mapFailure { it.mapClientException() }
    }
}
