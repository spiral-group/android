/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.spiral.SpiralClient
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.profile.SpiralProfileFieldsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeSpiralClient(
    override val presence: SpiralPresenceService = FakeSpiralPresenceService(),
    override val profileFields: SpiralProfileFieldsService = FakeSpiralProfileFieldsService(),
    override val callHistory: SpiralCallHistory? = null,
    /** Everyone is a person unless a test says otherwise, with [accountKinds]. */
    private val accountKindResult: (String) -> SpiralAccountKind = { SpiralAccountKind.PERSON },
    private val nameAnswersResult: (String, List<String>) -> Boolean = { _, _ -> lambdaError() },
    private val ownServerNameResult: () -> Result<String> = { Result.success("server.org") },
    private val uploadEncryptedMediaResult: (ByteArray) -> Result<SpiralEncryptedUpload> = { lambdaError() },
    private val fetchPostArtifactResult: suspend (MediaSource) -> Result<ByteArray> = { lambdaError() },
    private val fetchIgnoredUsersResult: () -> Result<List<UserId>> = { lambdaError() },
    private val contactMatchStaysResult: suspend (UserId) -> Boolean = { lambdaError() },
    private val newerAccessTokenResult: suspend (String) -> String? = { lambdaError() },
) : SpiralClient {
    override fun accountKind(userId: String): SpiralAccountKind = accountKindResult(userId)

    override fun nameAnswers(query: String, names: List<String>): Boolean = nameAnswersResult(query, names)

    override fun ownServerName(): Result<String> = ownServerNameResult()

    override suspend fun uploadEncryptedMedia(data: ByteArray): Result<SpiralEncryptedUpload> = simulateLongTask {
        uploadEncryptedMediaResult(data)
    }

    override suspend fun fetchPostArtifact(source: MediaSource): Result<ByteArray> = fetchPostArtifactResult(source)

    override suspend fun fetchIgnoredUsers(): Result<List<UserId>> = simulateLongTask { fetchIgnoredUsersResult() }

    override suspend fun contactMatchStays(userId: UserId): Boolean = contactMatchStaysResult(userId)

    override suspend fun newerAccessToken(rejected: String): String? = newerAccessTokenResult(rejected)
}

/** A test's own answers of Rust's `spiral_account_kind`, id for id as written; anyone else is a person. No rule of Rust's is copied here. */
fun accountKinds(vararg kinds: Pair<String, SpiralAccountKind>): (String) -> SpiralAccountKind {
    val table = kinds.toMap()
    return { table[it] ?: SpiralAccountKind.PERSON }
}
