/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.SpiralClient
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.profile.SpiralProfileFieldsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeSpiralClient(
    override val presence: SpiralPresenceService = FakeSpiralPresenceService(),
    override val profileFields: SpiralProfileFieldsService = FakeSpiralProfileFieldsService(),
    private val uploadEncryptedMediaResult: (ByteArray) -> Result<SpiralEncryptedUpload> = { lambdaError() },
    private val fetchPostArtifactResult: suspend (MediaSource) -> Result<ByteArray> = { lambdaError() },
    private val fetchIgnoredUsersResult: () -> Result<List<UserId>> = { lambdaError() },
    private val newerAccessTokenResult: suspend (String) -> String? = { lambdaError() },
) : SpiralClient {
    override suspend fun uploadEncryptedMedia(data: ByteArray): Result<SpiralEncryptedUpload> = simulateLongTask {
        uploadEncryptedMediaResult(data)
    }

    override suspend fun fetchPostArtifact(source: MediaSource): Result<ByteArray> = fetchPostArtifactResult(source)

    override suspend fun fetchIgnoredUsers(): Result<List<UserId>> = simulateLongTask { fetchIgnoredUsersResult() }

    override suspend fun newerAccessToken(rejected: String): String? = newerAccessTokenResult(rejected)
}
