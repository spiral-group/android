/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.SpiralClient
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.media.toRustMediaSource
import io.element.android.libraries.matrix.impl.spiral.presence.RustSpiralPresenceService
import io.element.android.libraries.matrix.impl.spiral.profile.RustSpiralProfileFieldsService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.use
import org.matrix.rustcomponents.sdk.SpiralArtifactFetchException as RustSpiralArtifactFetchException

class RustSpiralClient(
    private val client: Client,
    private val dispatcher: CoroutineDispatcher,
) : SpiralClient {
    override val presence = RustSpiralPresenceService(client, dispatcher)

    override val profileFields = RustSpiralProfileFieldsService(client, dispatcher)

    override suspend fun uploadEncryptedMedia(data: ByteArray): Result<SpiralEncryptedUpload> = withContext(dispatcher) {
        runCatchingExceptions {
            val upload = client.uploadEncryptedMedia(data)
            SpiralEncryptedUpload(mxcUri = upload.mxcUri, fileJson = upload.fileJson)
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun fetchPostArtifact(source: MediaSource): Result<ByteArray> = withContext(dispatcher) {
        runCatchingExceptions {
            source.toRustMediaSource().use { client.spiralPostArtifactFetch(it) }
        }.mapFailure { it.mapArtifactFetchException() }
    }

    override suspend fun fetchIgnoredUsers(): Result<List<UserId>> = withContext(dispatcher) {
        runCatchingExceptions {
            client.ignoredUsers().map(::UserId)
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun newerAccessToken(rejected: String): String? = withContext(dispatcher) { client.spiralNewerAccessToken(rejected) }
}

private fun Throwable.mapArtifactFetchException(): Throwable = when (this) {
    is RustSpiralArtifactFetchException.TooLarge -> SpiralArtifactFetchException.TooLarge(atLeast.coerceAtMost(Long.MAX_VALUE.toULong()).toLong())
    is RustSpiralArtifactFetchException.NotFound -> SpiralArtifactFetchException.NotFound()
    is RustSpiralArtifactFetchException.Undecryptable -> SpiralArtifactFetchException.Undecryptable()
    is RustSpiralArtifactFetchException.Unavailable -> SpiralArtifactFetchException.Unavailable()
    else -> mapClientException()
}
