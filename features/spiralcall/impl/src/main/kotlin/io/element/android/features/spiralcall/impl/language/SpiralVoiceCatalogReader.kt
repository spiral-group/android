/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.withContext

/** The catalog's body as the platform sends it, for Rust to read (`spiral_voice_languages_parse`). */
@ContributesBinding(AppScope::class)
class SpiralVoiceCatalogReader(
    private val matrixClientProvider: MatrixClientProvider,
    private val agentPlatformClientFactory: AgentPlatformClientFactory,
    private val dispatchers: CoroutineDispatchers,
) : VoiceCatalogReader {
    override suspend fun read(sessionId: SessionId): Result<String> {
        val matrixClient = matrixClientProvider.getOrRestore(sessionId).getOrElse { return Result.failure(it) }
        return when (val answer = agentPlatformClientFactory.create(matrixClient).sessionControls.getVoiceLanguages()) {
            is AgentPlatformResult.Failure -> Result.failure(answer.error)
            is AgentPlatformResult.Success -> answer.value.use { body -> withContext(dispatchers.io) { runCatchingExceptions { body.string() } } }
        }
    }
}
